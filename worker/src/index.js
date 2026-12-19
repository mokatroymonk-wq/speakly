/**
 * Speakly API proxy.
 *
 * The phone app sends the same JSON body it used to send to Gemini, plus the app token.
 * This worker adds the Gemini key (a Worker secret) and forwards the request.
 * The key never reaches the APK.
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

// Simple limit per IP: 30 requests a minute. Normal use stays far below it.
const LIMIT_PER_MINUTE = 30;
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

    if (!env.GEMINI_API_KEY) {
      return jsonResponse(
        geminiError("FAILED_PRECONDITION", "GEMINI_API_KEY is not set on the worker."),
        500,
      );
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
    try {
      JSON.parse(body);
    } catch {
      return jsonResponse(geminiError("INVALID_ARGUMENT", "Request body is not JSON."), 400);
    }

    const deadline = Date.now() + TOTAL_TIMEOUT_MS;
    let lastStatus = 503;
    let lastBody = "";
    const attempts = [];

    for (const model of MODELS) {
      if (Date.now() >= deadline) break;
      const withThinking = !noThinkingModels.has(model);
      let result = await callGemini(
        model,
        prepareBody(body, withThinking),
        env.GEMINI_API_KEY,
        deadline,
      );
      if (result.status === 400 && withThinking) {
        // This model refuses thinkingBudget 0. Remember that and ask again without it.
        noThinkingModels.add(model);
        result = await callGemini(model, prepareBody(body, false), env.GEMINI_API_KEY, deadline);
      }
      attempts.push(`${model}:${result.status}`);
      if (result.status >= 200 && result.status < 300) {
        return new Response(result.text, {
          status: 200,
          headers: {
            "content-type": "application/json; charset=utf-8",
            "cache-control": "no-store",
            "x-speakly-model": model,
          },
        });
      }
      lastStatus = result.status;
      lastBody = result.text;
      // Busy, missing, too slow or broken: try the next model at once.
      if (
        result.status === 400 ||
        result.status === 404 ||
        result.status === 408 ||
        result.status === 429 ||
        result.status === 504 ||
        result.status >= 500
      ) {
        continue;
      }
      // Other errors belong to this request, not to the model choice.
      return new Response(result.text, {
        status: result.status,
        headers: { "content-type": "application/json; charset=utf-8" },
      });
    }

    const failure = lastBody
      ? lastBody
      : JSON.stringify(geminiError("UNAVAILABLE", "No model answered."));
    return new Response(failure, {
      status: lastStatus >= 500 || lastStatus === 429 || lastStatus === 504 ? 503 : lastStatus,
      headers: {
        "content-type": "application/json; charset=utf-8",
        "x-speakly-attempts": attempts.join(","),
      },
    });
  },
};
