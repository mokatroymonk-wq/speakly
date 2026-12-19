/**
 * Speakly API proxy.
 *
 * The phone app sends the same JSON body it used to send to Gemini, plus the app token.
 * This worker adds the Gemini key (a Worker secret) and forwards the request.
 * The key never reaches the APK.
 */

const MODELS = [
  "gemini-3.8-flash",
  "gemini-3.5-flash-lite",
  "gemini-3.6-flash",
];

const GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models";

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

    let lastStatus = 502;
    let lastBody = "";
    for (const model of MODELS) {
      const target =
        `${GEMINI_BASE}/${model}:generateContent?key=` +
        encodeURIComponent(env.GEMINI_API_KEY);
      let response;
      try {
        response = await fetch(target, {
          method: "POST",
          headers: { "content-type": "application/json" },
          body,
        });
      } catch {
        return jsonResponse(
          geminiError("UNAVAILABLE", "Gemini is not reachable right now."),
          503,
        );
      }
      const text = await response.text();
      if (response.ok) {
        return new Response(text, {
          status: 200,
          headers: {
            "content-type": "application/json; charset=utf-8",
            "cache-control": "no-store",
          },
        });
      }
      lastStatus = response.status;
      lastBody = text;
      // Model missing or busy: try the next one.
      if (response.status === 404 || response.status === 429) continue;
      return new Response(text, {
        status: response.status,
        headers: { "content-type": "application/json; charset=utf-8" },
      });
    }

    return new Response(lastBody || JSON.stringify(geminiError("UNAVAILABLE", "No model answered.")), {
      status: lastStatus,
      headers: { "content-type": "application/json; charset=utf-8" },
    });
  },
};
