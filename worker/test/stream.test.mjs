// Checks the streamed chat answer without a network: SSE reading, forwarding, and the
// first-text limit. Run with: node --test worker/test/stream.test.mjs
import assert from "node:assert/strict";
import test from "node:test";
import { openGeminiStream, readSseChunk, streamResponse } from "../src/index.js";

const encoder = new TextEncoder();

function dataLine(text) {
  return `data: ${JSON.stringify({
    candidates: [{ content: { parts: [{ text }] } }],
  })}\n`;
}

test("SSE text is read even when a line is cut in two", () => {
  const sse = dataLine('{"reply":"Hi') + dataLine(' there!"}');
  const first = readSseChunk(sse.slice(0, 40));
  const second = readSseChunk(first.rest + sse.slice(40));
  assert.equal([...first.texts, ...second.texts].join(""), '{"reply":"Hi there!"}');
});

test("a thought part is not spoken", () => {
  const line = `data: {"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"y"}]}}]}\n`;
  assert.equal(readSseChunk(line).texts.join(""), "y");
});

test("the open stream is forwarded as plain text and then closed", async () => {
  const chunks = [encoder.encode(dataLine(" more")), encoder.encode(dataLine(" words."))];
  const reader = {
    read: async () => (chunks.length ? { done: false, value: chunks.shift() } : { done: true }),
    cancel() {},
  };
  const response = streamResponse(
    { texts: ['{"reply":"Hi'], reader, pending: "", decoder: new TextDecoder() },
    "gemini-test",
    ["gemini-test:200"],
  );
  assert.equal(response.status, 200);
  assert.equal(response.headers.get("x-speakly-model"), "gemini-test");
  assert.equal(await response.text(), '{"reply":"Hi more words.');
});

test("the first text is returned while the model is still writing", async () => {
  globalThis.fetch = async () =>
    new Response(
      new ReadableStream({
        start(controller) {
          controller.enqueue(encoder.encode(dataLine("first")));
          controller.enqueue(encoder.encode(dataLine(" second")));
          controller.close();
        },
      }),
      { status: 200 },
    );
  const opened = await openGeminiStream("m", "{}", "k", Date.now() + 5000);
  assert.equal(opened.status, 200);
  assert.equal(opened.texts.join(""), "first");
});

test("a refused model keeps its status", async () => {
  globalThis.fetch = async () => new Response('{"error":{}}', { status: 429 });
  const opened = await openGeminiStream("m", "{}", "k", Date.now() + 5000);
  assert.equal(opened.status, 429);
});

test("a stream that never ends is closed at the total limit", async () => {
  const chunks = [encoder.encode(dataLine("first"))];
  const reader = {
    read: () =>
      chunks.length
        ? Promise.resolve({ done: false, value: chunks.shift() })
        : new Promise(() => {}),
    cancel() {},
  };
  const response = streamResponse(
    { texts: [], reader, pending: "", decoder: new TextDecoder() },
    "gemini-test",
    ["gemini-test:200"],
    Date.now() + 150,
  );
  const started = Date.now();
  assert.equal(await response.text(), "first");
  const waited = Date.now() - started;
  assert.ok(waited < 3000, `waited ${waited} ms`);
});

test("a silent model is dropped after the first-text limit", async () => {
  globalThis.fetch = (url, options) =>
    new Promise((resolve, reject) => {
      options.signal.addEventListener("abort", () => reject(new Error("aborted")));
    });
  const started = Date.now();
  const opened = await openGeminiStream("m", "{}", "k", Date.now() + 20000);
  const waited = Date.now() - started;
  assert.equal(opened.status, 504);
  assert.ok(waited >= 3500 && waited < 8000, `waited ${waited} ms`);
});
