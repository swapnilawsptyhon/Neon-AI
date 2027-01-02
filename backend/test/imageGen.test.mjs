import assert from 'node:assert/strict';
import test from 'node:test';
import {
  createImageGenerationService,
  IMAGE_FALLBACK_MODEL,
  IMAGE_PRIMARY_MODEL,
  IMAGE_TOTAL_TIMEOUT_MS,
  isImageGenerationPrompt,
  optimizeImagePromptForSpeed,
  validateImageGenRequest,
} from '../src/imageGen.mjs';

test('imageGen detects image prompts and tightens filler phrases for speed', () => {
  assert.equal(isImageGenerationPrompt('make a image of a neon skyline'), true);
  assert.equal(isImageGenerationPrompt('/image futuristic soccer stadium'), true);
  assert.equal(isImageGenerationPrompt('how do I create an image in Compose?'), false);
  assert.equal(isImageGenerationPrompt('analyze this image'), false);

  assert.equal(
    optimizeImagePromptForSpeed('Please can you make an image of   a neon   skyline'),
    'a neon skyline'
  );
  assert.equal(optimizeImagePromptForSpeed('x '.repeat(300)).length <= 400, true);

  const valid = validateImageGenRequest({ prompt: 'Please draw a glowing dragon' });
  assert.equal(valid.error, undefined);
  assert.equal(valid.value.fastPrompt, 'a glowing dragon');

  const badMime = validateImageGenRequest({
    prompt: 'test',
    referenceImage: { mimeType: 'image/svg+xml', dataBase64: 'AAAA' },
  });
  assert.ok(badMime.error);
});

test('imageGen calls Nano Banana 3 with MINIMAL thinking and 1K image-only config', async () => {
  const seen = [];
  const svc = createImageGenerationService({
    aiConfig: { geminiApiKey: 'test-key-123', geminiBaseUrl: 'https://example.invalid' },
    fetchImpl: async (url, init) => {
      seen.push({ url, body: JSON.parse(init.body) });
      return new Response(
        JSON.stringify({
          candidates: [
            { content: { parts: [{ inlineData: { mimeType: 'image/png', data: 'iVBORw0KGgo=' } }] } },
          ],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    },
  });

  assert.equal(svc.totalTimeoutMs, 45_000);
  const res = await svc.generateImage({ prompt: 'make an image of a cyber cat' });
  assert.equal(res.model, IMAGE_PRIMARY_MODEL);
  assert.equal(res.fallbackTriggered, false);
  assert.equal(seen.length, 1);
  assert.match(seen[0].url, /gemini-nano-banana-3:generateContent/);
  assert.deepEqual(seen[0].body.generationConfig, {
    responseModalities: ['IMAGE'],
    thinkingConfig: { thinkingLevel: 'MINIMAL' },
    imageConfig: { imageSize: '1K' },
  });
  assert.equal(seen[0].body.contents[0].parts[0].text, 'a cyber cat');
});

test('imageGen falls back to Nano Banana 2 on 503 or timeout inside 45s budget', async () => {
  const calls = [];
  const svc = createImageGenerationService({
    aiConfig: { geminiApiKey: 'test-key-123', geminiBaseUrl: 'https://example.invalid' },
    totalTimeoutMs: IMAGE_TOTAL_TIMEOUT_MS,
    fetchImpl: async (url) => {
      calls.push(url);
      if (calls.length === 1) {
        return new Response(JSON.stringify({ error: { message: 'overloaded' } }), { status: 503 });
      }
      return new Response(
        JSON.stringify({
          candidates: [
            { content: { parts: [{ inlineData: { mimeType: 'image/png', data: 'iVBORw0KGgo=' } }] } },
          ],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    },
  });

  const res = await svc.generateImage({ prompt: 'draw a mountain sunrise' });
  assert.equal(calls.length, 2);
  assert.match(calls[0], /gemini-nano-banana-3:generateContent/);
  assert.match(calls[1], /gemini-nano-banana-2\.1:generateContent/);
  assert.equal(res.model, IMAGE_FALLBACK_MODEL);
  assert.equal(res.displayName, 'Nano Banana 2');
  assert.equal(res.fallbackTriggered, true);
});

test('imageGen does not fall back on non-transient 403 error', async () => {
  let calls = 0;
  const svc = createImageGenerationService({
    aiConfig: { geminiApiKey: 'test-key-123', geminiBaseUrl: 'https://example.invalid' },
    fetchImpl: async () => {
      calls += 1;
      return new Response(JSON.stringify({ error: { message: 'Invalid key' } }), { status: 403 });
    },
  });

  await assert.rejects(() => svc.generateImage({ prompt: 'draw a star' }), /Invalid key/);
  assert.equal(calls, 1);
});

test('imageGen reports NOT_CONFIGURED when GEMINI_API_KEY is missing', async () => {
  const svc = createImageGenerationService({ aiConfig: {} });
  assert.equal(svc.isConfigured, false);
  await assert.rejects(() => svc.generateImage({ prompt: 'draw a moon' }), (err) => {
    assert.equal(err.statusCode, 503);
    assert.equal(err.code, 'NOT_CONFIGURED');
    return true;
  });
});
