/**
 * Speakly API proxy.
 *
 * The app sends JSON with the app token. This worker adds the Gemini key and calls Gemini.
 * It also makes the voice: the app sends one sentence, the worker returns ready-to-play audio.
 * The keys never reach the APK.
 *
 * Routes:
 *   GET  /                 health check
 *   POST /v1/generate      the Gemini JSON answer (summary, placement)
 *   POST /v1/chat          the answer as plain text (the reply JSON), ready to read and speak
 *   POST /v1/tts           WAV audio for one sentence (Cloudflare Workers AI voice)
 *
 * Speed rules:
 * - The fastest model goes first.
 * - Thinking is off, so the model answers at once.
 * - Each attempt has a short timeout; a slow or busy model is skipped.
 * - The answer is cut at a small token count, so it finishes sooner.
 * - /v1/chat streams the text: the first words reach the app in about a second,
 *   while the model is still writing the rest. The app shows the reply and starts the
 *   voice at once, instead of waiting for the whole answer.
 */

// Fastest first. A dead or busy model never holds the whole request.
const MODELS = [
  "gemini-3.5-flash-lite",
  "gemini-3.8-flash",
  "gemini-3.6-flash",
];

const GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models";

// Stop one model attempt after this long and try the next model.
const ATTEMPT_TIMEOUT_MS = 6 * 1000;
// Give up on the whole request after this long, so the app shows its error, not a hang.
const TOTAL_TIMEOUT_MS = 20 * 1000;
// A streamed answer must start within this time. A silent model is skipped.
const STREAM_FIRST_TEXT_MS = 4 * 1000;
// The whole streamed answer has this long. It keeps a dead link from hanging.
const STREAM_TOTAL_MS = 20 * 1000;
// Models that answered 400 to the thinking setting. The worker remembers them.
const noThinkingModels = new Set();
// Short answers finish faster. 1024 tokens is enough for the reply, correction and new words.
const MAX_OUTPUT_TOKENS = 1024;

// Voice models, best first. Both return raw audio, so the app can play while it downloads.
const VOICE_MODELS = ["@cf/deepgram/aura-2-en", "@cf/deepgram/aura-1"];
// Aura-1 has its own speaker names. A voice from another model is rejected.
const AURA1_SPEAKERS = {
  luna: "luna",
  arcas: "arcas",
  asteria: "asteria",
  draco: "orion",
  orion: "orion",
  athena: "athena",
  hera: "hera",
  zeus: "zeus",
  apollo: "orion",
  juno: "hera",
};
const VOICE_SAMPLE_RATE = 24000;
const MAX_TTS_CHARS = 1200;

// Simple limit per IP: 60 chat requests a minute. Normal use stays far below it.
const LIMIT_PER_MINUTE = 60;
// The voice sends one request per sentence, so it needs a higher allowance. Otherwise a
// long reply on a shared mobile network (one IP for many phones) runs out of requests and
// the voice goes quiet in the middle of the answer.
const LIMIT_TTS_PER_MINUTE = 300;
const WINDOW_MS = 60 * 1000;
const MAX_BODY_BYTES = 300 * 1024;
const buckets = new Map();

function allowRequest(ip, limit = LIMIT_PER_MINUTE) {
  const now = Date.now();
  if (buckets.size > 5000) buckets.clear();
  const current = buckets.get(ip);
  if (!current || now >= current.reset) {
    buckets.set(ip, { count: 1, reset: now + WINDOW_MS });
    return true;
  }
  if (current.count >= limit) return false;
  current.count += 1;
  return true;
}

function jsonResponse(body, status) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
    },
  });
}

function geminiError(status, message) {
  return { error: { status, message } };
}

/** Add the speed settings to the incoming body, keeping everything else. */
function prepareBody(rawBody, withThinkingConfig) {
  const root = JSON.parse(rawBody);
  const config = root.generationConfig && typeof root.generationConfig === "object"
    ? root.generationConfig
    : {};
  config.maxOutputTokens = MAX_OUTPUT_TOKENS;
  if (withThinkingConfig) {
    // Turn thinking off: the answer comes back much sooner.
    config.thinkingConfig = { thinkingBudget: 0 };
  } else {
    delete config.thinkingConfig;
  }
  root.generationConfig = config;
  return JSON.stringify(root);
}

async function callGemini(model, body, key, deadline) {
  const target = `${GEMINI_BASE}/${model}:generateContent?key=` + encodeURIComponent(key);
  const left = deadline - Date.now();
  if (left <= 0) return { status: 504, text: "" };
  const controller = new AbortController();
  const budget = Math.min(ATTEMPT_TIMEOUT_MS, left);
  let timer;
  // Race the call against a timer, so a hung model is dropped even if abort is slow.
  const timeout = new Promise((resolve) => {
    timer = setTimeout(() => {
      controller.abort();
      resolve({ status: 504, text: "" });
    }, budget);
  });
  const call = (async () => {
    try {
      const response = await fetch(target, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body,
        signal: controller.signal,
      });
      const text = await response.text();
      return { status: response.status, text };
    } catch {
      // Timeout or network error: treat it like a busy model.
      return { status: 504, text: "" };
    }
  })();
  try {
    return await Promise.race([call, timeout]);
  } finally {
    clearTimeout(timer);
  }
}

/** The model text inside a Gemini answer, as it is (no trim), or "" when it is not there. */
function partText(geminiBody) {
  try {
    const root = JSON.parse(geminiBody);
    const parts = root?.candidates?.[0]?.content?.parts;
    if (!Array.isArray(parts)) return "";
    return parts
      .filter((part) => !part.thought && typeof part.text === "string")
      .map((part) => part.text)
      .join("");
  } catch {
    return "";
  }
}

/** The model text inside a Gemini answer, or "" when it is not there. */
function modelText(geminiBody) {
  return partText(geminiBody).trim();
}

/** Splits the text of an SSE stream into the model text pieces and the unfinished rest. */
function readSseChunk(text) {
  const texts = [];
  let rest = text;
  let index = rest.indexOf("\n");
  while (index >= 0) {
    const line = rest.slice(0, index).trim();
    rest = rest.slice(index + 1);
    index = rest.indexOf("\n");
    if (!line.startsWith("data:")) continue;
    const data = line.slice(5).trim();
    if (!data || data === "[DONE]") continue;
    const piece = partText(data);
    if (piece) texts.push(piece);
  }
  return { texts, rest };
}

/**
 * Opens a streamed model answer and waits for its first text.
 * Returns the open reader when the model started writing, or the failure status.
 * A model that stays silent is dropped after STREAM_FIRST_TEXT_MS.
 */
async function openGeminiStream(model, body, key, deadline) {
  const left = deadline - Date.now();
  if (left <= 0) return { status: 504, text: "" };
  const target =
    `${GEMINI_BASE}/${model}:streamGenerateContent?alt=sse&key=` + encodeURIComponent(key);
  const controller = new AbortController();
  const budget = Math.min(STREAM_FIRST_TEXT_MS, left);
  const timer = setTimeout(() => controller.abort(), budget);
  let response;
  try {
    response = await fetch(target, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body,
      signal: controller.signal,
    });
  } catch {
    clearTimeout(timer);
    return { status: 504, text: "" };
  }
  if (!response.ok || !response.body) {
    clearTimeout(timer);
    let text = "";
    try {
      text = await response.text();
    } catch {
      text = "";
    }
    return { status: response.status || 504, text };
  }
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let pending = "";
  const texts = [];
  while (texts.length === 0) {
    let chunk;
    try {
      // The timer aborts the request, so this read never waits forever.
      chunk = await reader.read();
    } catch {
      clearTimeout(timer);
      try {
        reader.cancel();
      } catch {
        // The stream is already gone.
      }
      return { status: 504, text: "" };
    }
    if (chunk.done) {
      clearTimeout(timer);
      return { status: 200, texts, reader: null, pending: "", decoder };
    }
    pending += decoder.decode(chunk.value, { stream: true });
    const parsed = readSseChunk(pending);
    pending = parsed.rest;
    for (const piece of parsed.texts) texts.push(piece);
  }
  clearTimeout(timer);
  return { status: 200, texts, reader, pending, decoder };
}

/** Reads the next piece of a stream, but never waits past [deadline] (0 means no limit). */
function readWithDeadline(reader, deadline) {
  if (!deadline) return reader.read();
  const left = deadline - Date.now();
  if (left <= 0) return Promise.resolve({ done: true, timedOut: true });
  let timer;
  return Promise.race([
    reader.read(),
    new Promise((resolve) => {
      timer = setTimeout(() => resolve({ done: true, timedOut: true }), left);
    }),
  ]).finally(() => clearTimeout(timer));
}

/**
 * Wraps an open model stream in a plain text answer, piece by piece.
 * The whole answer is limited to [deadline] (a time in ms), so a model that keeps writing
 * or a link that stays open never holds the request past its time. The app then gets the
 * text it has and asks nothing more.
 */
function streamResponse(opened, model, attempts, deadline = 0) {
  const encoder = new TextEncoder();
  const state = {
    reader: opened.reader,
    decoder: opened.decoder,
    pending: opened.pending,
    first: opened.texts,
    finished: opened.reader === null,
    deadline,
  };
  const pastDeadline = () => state.deadline > 0 && Date.now() >= state.deadline;
  const stopReading = () => {
    state.finished = true;
    try {
      state.reader?.cancel();
    } catch {
      // The stream is already gone.
    }
  };
  const stream = new ReadableStream({
    async pull(controller) {
      if (state.first.length > 0) {
        controller.enqueue(encoder.encode(state.first.join("")));
        state.first = [];
        return;
      }
      if (pastDeadline()) stopReading();
      while (!state.finished && !pastDeadline()) {
        let chunk;
        try {
          chunk = await readWithDeadline(state.reader, state.deadline);
        } catch {
          state.finished = true;
          break;
        }
        if (chunk.done) {
          if (chunk.timedOut) stopReading();
          state.finished = true;
          break;
        }
        state.pending += state.decoder.decode(chunk.value, { stream: true });
        const parsed = readSseChunk(state.pending);
        state.pending = parsed.rest;
        const text = parsed.texts.join("");
        if (text) {
          controller.enqueue(encoder.encode(text));
          return;
        }
      }
      if (pastDeadline()) stopReading();
      controller.close();
    },
    cancel() {
      state.finished = true;
      try {
        state.reader?.cancel();
      } catch {
        // The stream is already gone.
      }
    },
  });
  return new Response(stream, {
    status: 200,
    headers: {
      "content-type": "text/plain; charset=utf-8",
      "cache-control": "no-store",
      "x-speakly-model": model,
      "x-speakly-attempts": attempts.join(","),
    },
  });
}

/** The streamed chat answer: the first model that starts writing wins. */
async function streamAnswer(rawBody, key, deadline) {
  const attempts = [];
  let lastStatus = 503;
  let lastText = "";
  let onlyQuota = true;
  const record = (model, status) => {
    attempts.push(`${model}:${status}`);
    if (status !== 429) onlyQuota = false;
  };
  const started = (opened) =>
    opened.status === 200 && Array.isArray(opened.texts) && opened.texts.length > 0;

  for (const model of MODELS) {
    if (Date.now() >= deadline) break;
    const withThinking = !noThinkingModels.has(model);
    let opened = await openGeminiStream(model, prepareBody(rawBody, withThinking), key, deadline);
    if (opened.status === 400 && withThinking) {
      // This model refuses thinkingBudget 0. Remember that and ask again without it.
      noThinkingModels.add(model);
      opened = await openGeminiStream(model, prepareBody(rawBody, false), key, deadline);
    }
    record(model, opened.status);
    if (started(opened)) {
      return { streamed: streamResponse(opened, model, attempts, deadline), attempts };
    }
    if (opened.status === 200) {
      // The model ended without any text.
      lastStatus = 502;
      lastText = JSON.stringify(geminiError("UNAVAILABLE", "The model answer was empty."));
      continue;
    }
    lastStatus = opened.status;
    lastText = opened.text || "";
  }

  // One last quick try with the fastest model, so a short busy moment never stops the chat.
  if (!onlyQuota && Date.now() < deadline) {
    const model = MODELS[0];
    const opened = await openGeminiStream(
      model,
      prepareBody(rawBody, !noThinkingModels.has(model)),
      key,
      deadline,
    );
    record(model, opened.status);
    if (started(opened)) {
      return { streamed: streamResponse(opened, model, attempts, deadline), attempts };
    }
    lastStatus = opened.status === 200 ? 502 : opened.status;
    lastText = opened.text || lastText;
  }

  return { model: "", text: lastText, status: lastStatus, attempts, onlyQuota };
}

/** The error answer, with the reason the app shows. */
function failureResponse(result) {
  // All models are out of free quota: keep 429, so the app says the quota is used up.
  // Anything else is a busy service: 503, so the app says try again in a moment.
  const status = result.onlyQuota
    ? 429
    : (result.status >= 500 || result.status === 429 || result.status === 504 ? 503 : result.status);
  const body = result.onlyQuota
    ? JSON.stringify(geminiError("RESOURCE_EXHAUSTED", "The free quota of every model is used up."))
    : (result.text || JSON.stringify(geminiError("UNAVAILABLE", "No model answered.")));
  return new Response(body, {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-speakly-attempts": result.attempts.join(","),
    },
  });
}

/** The first answer from the first model that answers. */
async function answer(rawBody, key, deadline) {
  const attempts = [];
  let lastStatus = 503;
  let lastText = "";
  // True while every model check has been a 429: the free quota of all models is used up.
  let onlyQuota = true;
  const record = (model, status) => {
    attempts.push(`${model}:${status}`);
    if (status !== 429) onlyQuota = false;
  };
  for (const model of MODELS) {
    if (Date.now() >= deadline) break;
    const withThinking = !noThinkingModels.has(model);
    let result = await callGemini(model, prepareBody(rawBody, withThinking), key, deadline);
    if (result.status === 400 && withThinking) {
      // This model refuses thinkingBudget 0. Remember that and ask again without it.
      noThinkingModels.add(model);
      result = await callGemini(model, prepareBody(rawBody, false), key, deadline);
    }
    record(model, result.status);
    if (result.status >= 200 && result.status < 300) {
      return { model, text: result.text, status: 200, attempts, onlyQuota };
    }
    lastStatus = result.status;
    lastText = result.text;
  }
  // One last quick try with the fastest model, so a short busy moment never stops the chat.
  if (!onlyQuota && Date.now() < deadline) {
    const model = MODELS[0];
    const result = await callGemini(model, prepareBody(rawBody, !noThinkingModels.has(model)), key, deadline);
    record(model, result.status);
    if (result.status >= 200 && result.status < 300) {
      return { model, text: result.text, status: 200, attempts, onlyQuota };
    }
    lastStatus = result.status;
    lastText = result.text;
  }
  return { model: "", text: lastText, status: lastStatus, attempts, onlyQuota };
}

/** One sentence of audio. The app plays it as soon as the bytes arrive. */
async function handleTts(env, body) {
  if (!env.AI) {
    return jsonResponse(
      geminiError("FAILED_PRECONDITION", "The AI binding is not set on the worker."),
      500,
    );
  }
  let text = "";
  let speaker = "luna";
  try {
    const payload = JSON.parse(body);
    text = typeof payload.text === "string" ? payload.text.trim() : "";
    if (typeof payload.speaker === "string" && payload.speaker.trim()) {
      speaker = payload.speaker.trim().toLowerCase();
    }
  } catch {
    return jsonResponse(geminiError("INVALID_ARGUMENT", "Body is not JSON."), 400);
  }
  if (!text) {
    return jsonResponse(geminiError("INVALID_ARGUMENT", "Text is empty."), 400);
  }
  if (text.length > MAX_TTS_CHARS) {
    // Cut at the last sentence end, so the voice never stops in the middle of a word.
    const cut = text.slice(0, MAX_TTS_CHARS);
    const end = Math.max(cut.lastIndexOf("."), cut.lastIndexOf("!"), cut.lastIndexOf("?"));
    text = (end > 40 ? cut.slice(0, end + 1) : cut).trim();
  }

  for (const model of VOICE_MODELS) {
    const name = model === "@cf/deepgram/aura-1"
      ? (AURA1_SPEAKERS[speaker] || "luna")
      : speaker;
    try {
      const audio = await env.AI.run(model, {
        text,
        speaker: name,
        encoding: "linear16",
        container: "wav",
        sample_rate: VOICE_SAMPLE_RATE,
      }, { returnRawResponse: true });
      if (!audio || !audio.ok || !audio.body) continue;
      return new Response(audio.body, {
        status: 200,
        headers: {
          "content-type": "audio/wav",
          "cache-control": "no-store",
          "x-speakly-voice": `${model}:${name}`,
        },
      });
    } catch {
      // Try the next voice model.
    }
  }
  return jsonResponse(geminiError("UNAVAILABLE", "The voice is not available."), 503);
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (request.method === "GET") {
      return jsonResponse({ ok: true, service: "speakly-api" }, 200);
    }
    if (request.method !== "POST") {
      return jsonResponse(geminiError("INVALID_ARGUMENT", "Only POST is allowed."), 405);
    }

    const token = request.headers.get("x-speakly-token") || "";
    if (!env.APP_TOKEN || token !== env.APP_TOKEN) {
      return jsonResponse(geminiError("UNAUTHENTICATED", "Bad app token."), 401);
    }

    const ip = request.headers.get("cf-connecting-ip") || url.hostname;
    const isTts = url.pathname === "/v1/tts";
    const allowed = isTts
      ? allowRequest(`${ip}|voice`, LIMIT_TTS_PER_MINUTE)
      : allowRequest(ip);
    if (!allowed) {
      return jsonResponse(
        geminiError("RESOURCE_EXHAUSTED", "Too many requests. Try again in a minute."),
        429,
      );
    }

    const body = await request.text();
    if (body.length > MAX_BODY_BYTES) {
      return jsonResponse(geminiError("INVALID_ARGUMENT", "Request body is too large."), 413);
    }

    if (url.pathname === "/v1/tts") {
      return handleTts(env, body);
    }

    if (!env.GEMINI_API_KEY) {
      return jsonResponse(
        geminiError("FAILED_PRECONDITION", "GEMINI_API_KEY is not set on the worker."),
        500,
      );
    }

    try {
      JSON.parse(body);
    } catch {
      return jsonResponse(geminiError("INVALID_ARGUMENT", "Request body is not JSON."), 400);
    }

    if (url.pathname === "/v1/chat") {
      // Plain text, piece by piece: the model answer only. The app shows the reply and
      // speaks it while the rest is still being written.
      const chat = await streamAnswer(body, env.GEMINI_API_KEY, Date.now() + STREAM_TOTAL_MS);
      if (chat.streamed) return chat.streamed;
      return failureResponse(chat);
    }

    const deadline = Date.now() + TOTAL_TIMEOUT_MS;
    const result = await answer(body, env.GEMINI_API_KEY, deadline);
    if (result.status < 200 || result.status >= 300) return failureResponse(result);

    return new Response(result.text, {
      status: 200,
      headers: {
        "content-type": "application/json; charset=utf-8",
        "cache-control": "no-store",
        "x-speakly-model": result.model,
      },
    });
  },
};

// Exported for the worker checks (a Worker module only needs the default export).
export { readSseChunk, streamResponse, openGeminiStream };
