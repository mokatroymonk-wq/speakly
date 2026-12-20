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

// Simple limit per IP: 60 requests a minute. Normal use stays far below it.
const LIMIT_PER_MINUTE = 60;
const WINDOW_MS = 60 * 1000;
const MAX_BODY_BYTES = 300 * 1024;
const buckets = new Map();

function allowRequest(ip) {
  const now = Date.now();
  if (buckets.size > 5000) buckets.clear();
  const current = buckets.get(ip);
  if (!current || now >= current.reset) {
    buckets.set(ip, { count: 1, reset: now + WINDOW_MS });
    return true;
  }
  if (current.count >= LIMIT_PER_MINUTE) return false;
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

/** The model text inside a Gemini answer, or "" when it is not there. */
function modelText(geminiBody) {
  try {
    const root = JSON.parse(geminiBody);
    const parts = root?.candidates?.[0]?.content?.parts;
    if (!Array.isArray(parts)) return "";
    return parts
      .filter((part) => !part.thought && typeof part.text === "string")
      .map((part) => part.text)
      .join("")
      .trim();
  } catch {
    return "";
  }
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
  text = text.slice(0, MAX_TTS_CHARS);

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
    if (!allowRequest(ip)) {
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

    const deadline = Date.now() + TOTAL_TIMEOUT_MS;
    const result = await answer(body, env.GEMINI_API_KEY, deadline);

    if (result.status < 200 || result.status >= 300) {
      // All models are out of free quota: keep 429, so the app says the quota is used up.
      // Anything else is a busy service: 503, so the app says try again in a moment.
      const status = result.onlyQuota
        ? 429
        : (result.status >= 500 || result.status === 429 || result.status === 504 ? 503 : result.status);
      const failure = result.onlyQuota
        ? JSON.stringify(geminiError("RESOURCE_EXHAUSTED", "The free quota of every model is used up."))
        : (result.text || JSON.stringify(geminiError("UNAVAILABLE", "No model answered.")));
      return new Response(failure, {
        status,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "no-store",
          "x-speakly-attempts": result.attempts.join(","),
        },
      });
    }

    if (url.pathname === "/v1/chat") {
      // Plain text: the model answer only, so the app reads the reply and speaks it at once.
      const text = modelText(result.text);
      if (!text) {
        return new Response(
          JSON.stringify(geminiError("UNAVAILABLE", "The model answer was empty.")),
          {
            status: 502,
            headers: {
              "content-type": "application/json; charset=utf-8",
              "cache-control": "no-store",
              "x-speakly-attempts": result.attempts.join(","),
            },
          },
        );
      }
      return new Response(text, {
        status: 200,
        headers: {
          "content-type": "text/plain; charset=utf-8",
          "cache-control": "no-store",
          "x-speakly-model": result.model,
        },
      });
    }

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
