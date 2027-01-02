import { redactSecrets } from './crypto.mjs';

export const IMAGE_PRIMARY_MODEL = 'gemini-nano-banana-3';
export const IMAGE_FALLBACK_MODEL = 'gemini-nano-banana-2.1';
export const IMAGE_TOTAL_TIMEOUT_MS = 45_000;
export const IMAGE_PRIMARY_TIMEOUT_MS = 28_000;
const MAX_PROMPT_CHARS = 2_000;
const MAX_FAST_PROMPT_CHARS = 400;
const MAX_ATTACHMENT_BYTES = 4 * 1024 * 1024;
const MAX_ATTACHMENT_BASE64_CHARS = Math.ceil((MAX_ATTACHMENT_BYTES * 4) / 3) + 64;
const ALLOWED_REFERENCE_MIME_TYPES = new Set(['image/jpeg', 'image/png', 'image/webp']);
const BASE64_REGEX = /^[A-Za-z0-9+/]+={0,2}$/;

const IMAGE_SLASH_RE = /^\/(?:image|img)\s+(.+)$/is;
const IMAGE_QUESTION_EXCLUDE_RE =
  /^\s*(?:how\s+(?:do|can|to)|what\s+(?:is|are)|why\s+|explain|write\s+(?:code|a\s+function|kotlin|python|css|html|svg)|show\s+me\s+(?:code|how)|analyze|describe|summarize|read|extract|ocr)\b/i;
const IMAGE_REQUEST_RE =
  /(?:^|\b)(?:(?:please\s+)?(?:can|could|would)\s+you\s+)?(?:make|generate|create|draw|paint|sketch|render|design|produce)\s+(?:me\s+)?(?:an?\s+|the\s+)?(?:[a-z0-9-]+\s+){0,2}(?:image|picture|photo|pic|illustration|artwork|art|portrait|wallpaper|logo|icon|poster|sticker|cartoon|avatar)\b|^\s*(?:imagine|draw|paint|sketch|illustrate)\s+\S+/i;
const IMAGE_FILLER_PREFIX_RE =
  /^\s*(?:\/(?:image|img)\s+|(?:please\s+)?(?:(?:can|could|would)\s+you\s+)?(?:make|generate|create|draw|paint|sketch|render|produce|imagine)\s+(?:me\s+)?(?:(?:an?|the)\s+)?(?:image|picture|photo|pic|illustration|artwork|art)\s+(?:of|showing|with|depicting|about)\s+|(?:please\s+)?(?:(?:can|could|would)\s+you\s+)?(?:draw|paint|sketch|illustrate)\s+(?:me\s+)?)/i;

function hasValidImageMagicBytes(mimeType, buf) {
  if (!Buffer.isBuffer(buf) || buf.length === 0) return false;
  if (mimeType === 'image/jpeg') {
    return buf.length >= 3 && buf[0] === 0xff && buf[1] === 0xd8 && buf[2] === 0xff;
  }
  if (mimeType === 'image/png') {
    return (
      buf.length >= 8 &&
      buf[0] === 0x89 &&
      buf[1] === 0x50 &&
      buf[2] === 0x4e &&
      buf[3] === 0x47 &&
      buf[4] === 0x0d &&
      buf[5] === 0x0a &&
      buf[6] === 0x1a &&
      buf[7] === 0x0a
    );
  }
  if (mimeType === 'image/webp') {
    return (
      buf.length >= 12 &&
      buf.subarray(0, 4).toString('ascii') === 'RIFF' &&
      buf.subarray(8, 12).toString('ascii') === 'WEBP'
    );
  }
  return false;
}

export function isImageGenerationPrompt(rawPrompt) {
  const trimmed = String(rawPrompt || '').trim();
  if (!trimmed) return false;
  if (IMAGE_SLASH_RE.test(trimmed)) return true;
  if (IMAGE_QUESTION_EXCLUDE_RE.test(trimmed)) return false;
  return IMAGE_REQUEST_RE.test(trimmed);
}

export function optimizeImagePromptForSpeed(rawPrompt) {
  const trimmed = String(rawPrompt || '').trim();
  const stripped = trimmed.replace(IMAGE_FILLER_PREFIX_RE, '').trim();
  const compact = (stripped || trimmed).replace(/\s+/g, ' ').trim();
  return compact.length > MAX_FAST_PROMPT_CHARS
    ? compact.slice(0, MAX_FAST_PROMPT_CHARS).trimEnd()
    : compact;
}

export function validateImageGenRequest(body) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) {
    return { error: 'Request body must be a JSON object.' };
  }
  const prompt = String(body.prompt || '').trim();
  if (!prompt) {
    return { error: 'prompt is required.' };
  }
  if (prompt.length > MAX_PROMPT_CHARS) {
    return { error: `prompt must be ${MAX_PROMPT_CHARS} characters or fewer.` };
  }

  let referenceImage = null;
  if (body.referenceImage !== undefined && body.referenceImage !== null) {
    if (typeof body.referenceImage !== 'object' || Array.isArray(body.referenceImage)) {
      return { error: 'referenceImage must be an object with mimeType and dataBase64.' };
    }
    const mimeType = String(body.referenceImage.mimeType || '').trim().toLowerCase();
    if (!ALLOWED_REFERENCE_MIME_TYPES.has(mimeType)) {
      return { error: 'referenceImage mimeType must be image/jpeg, image/png, or image/webp.' };
    }
    const dataBase64 = String(body.referenceImage.dataBase64 || '').replace(/\s+/g, '');
    if (!dataBase64 || dataBase64.length > MAX_ATTACHMENT_BASE64_CHARS || !BASE64_REGEX.test(dataBase64)) {
      return { error: 'referenceImage dataBase64 is invalid or exceeds the 4 MB limit.' };
    }
    const decoded = Buffer.from(dataBase64, 'base64');
    if (decoded.byteLength <= 0 || decoded.byteLength > MAX_ATTACHMENT_BYTES) {
      return { error: 'referenceImage exceeds the 4 MB decoded size limit.' };
    }
    if (!hasValidImageMagicBytes(mimeType, decoded)) {
      return { error: 'referenceImage content does not match the declared mimeType.' };
    }
    referenceImage = { mimeType, dataBase64 };
  }

  return {
    value: {
      prompt,
      fastPrompt: optimizeImagePromptForSpeed(prompt),
      referenceImage,
    },
  };
}

function isTransientImageError(err) {
  const status = Number(err?.upstreamStatusCode ?? err?.statusCode ?? 0);
  if (status === 400 || status === 401 || status === 403) return false;
  if (status === 429 || status === 408 || status === 500 || status === 502 || status === 503 || status === 504) {
    return true;
  }
  if (err?.name === 'AbortError' || err?.code === 'EMPTY_IMAGE' || err?.code === 'TIMEOUT') {
    return true;
  }
  const lower = String(err?.message || '').toLowerCase();
  if (lower.includes('app check') || lower.includes('safety')) return false;
  return (
    lower.includes('timeout') ||
    lower.includes('timed out') ||
    lower.includes('overload') ||
    lower.includes('high demand') ||
    lower.includes('unavailable') ||
    lower.includes('quota') ||
    lower.includes('rate limit')
  );
}

function extractInlineImagePart(data) {
  const parts = data?.candidates?.[0]?.content?.parts;
  if (!Array.isArray(parts)) return null;
  for (const part of parts) {
    const inline = part?.inlineData || part?.inline_data;
    if (inline && typeof inline.data === 'string' && inline.data.length > 0) {
      return {
        mimeType: String(inline.mimeType || inline.mime_type || 'image/png'),
        dataBase64: inline.data,
      };
    }
  }
  return null;
}

/**
 * Fast Nano Banana 3 image generation with automatic Nano Banana 2 backup inside a hard 45s SLA.
 * Never fabricates placeholder images on failure.
 */
export function createImageGenerationService({
  aiConfig,
  fetchImpl = globalThis.fetch,
  totalTimeoutMs = IMAGE_TOTAL_TIMEOUT_MS,
  primaryTimeoutMs = IMAGE_PRIMARY_TIMEOUT_MS,
  now = () => Date.now(),
} = {}) {
  const isConfigured = Boolean(aiConfig?.geminiApiKey);
  const baseUrl = String(aiConfig?.geminiBaseUrl || 'https://generativelanguage.googleapis.com').replace(/\/+$/, '');

  async function invokeModel({ modelId, fastPrompt, referenceImage, timeoutMs }) {
    const endpoint = `${baseUrl}/v1beta/models/${encodeURIComponent(modelId)}:generateContent`;
    const parts = [];
    if (referenceImage) {
      parts.push({
        inlineData: {
          mimeType: referenceImage.mimeType,
          data: referenceImage.dataBase64,
        },
      });
    }
    parts.push({ text: fastPrompt });

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), Math.max(1, timeoutMs));
    try {
      const response = await fetchImpl(endpoint, {
        method: 'POST',
        signal: controller.signal,
        headers: {
          'x-goog-api-key': aiConfig.geminiApiKey,
          'Content-Type': 'application/json',
          Accept: 'application/json',
        },
        body: JSON.stringify({
          contents: [{ role: 'user', parts }],
          generationConfig: {
            responseModalities: ['IMAGE'],
            thinkingConfig: { thinkingLevel: 'MINIMAL' },
            imageConfig: { imageSize: '1K' },
          },
        }),
      });
      const rawText = await response.text().catch(() => '');
      let data = null;
      try {
        data = rawText ? JSON.parse(rawText) : null;
      } catch {
        data = null;
      }
      if (!response.ok) {
        const msg = redactSecrets(
          data?.error?.message || `Image generation failed on ${modelId} (HTTP ${response.status}).`
        );
        const err = new Error(msg);
        err.upstreamStatusCode = response.status;
        if (response.status === 429) {
          err.statusCode = 429;
          err.code = 'UPSTREAM_RATE_LIMIT';
          const retryAfter = Number.parseInt(String(response.headers?.get?.('retry-after') || ''), 10);
          if (Number.isFinite(retryAfter) && retryAfter > 0) {
            err.retryAfterSeconds = Math.min(retryAfter, 3600);
          }
        } else {
          err.statusCode = response.status >= 400 && response.status < 500 ? response.status : 502;
        }
        throw err;
      }
      if (data?.promptFeedback?.blockReason) {
        const err = new Error(`Image request blocked by safety policy (${data.promptFeedback.blockReason}).`);
        err.statusCode = 422;
        err.code = 'SAFETY_REFUSAL';
        throw err;
      }
      const imagePart = extractInlineImagePart(data);
      if (!imagePart) {
        const err = new Error(`${modelId} returned no image.`);
        err.statusCode = 502;
        err.code = 'EMPTY_IMAGE';
        throw err;
      }
      return imagePart;
    } catch (err) {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error(`${modelId} timed out after ${Math.round(timeoutMs / 1000)}s.`);
        timeoutErr.statusCode = 504;
        timeoutErr.code = 'TIMEOUT';
        throw timeoutErr;
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }
  }

  async function generateImage({ prompt, fastPrompt, referenceImage = null }) {
    if (!isConfigured) {
      const err = new Error('GEMINI_API_KEY is not configured on the backend server.');
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }

    const effectivePrompt = fastPrompt || optimizeImagePromptForSpeed(prompt);
    const startMs = now();
    const deadlineMs = startMs + totalTimeoutMs;
    const effectivePrimaryMs = Math.max(1, Math.min(primaryTimeoutMs, totalTimeoutMs));

    let fallbackReason = null;
    try {
      const image = await invokeModel({
        modelId: IMAGE_PRIMARY_MODEL,
        fastPrompt: effectivePrompt,
        referenceImage,
        timeoutMs: effectivePrimaryMs,
      });
      return {
        model: IMAGE_PRIMARY_MODEL,
        displayName: 'Nano Banana 3',
        fallbackTriggered: false,
        fallbackReason: null,
        promptUsed: effectivePrompt,
        latencyMs: Math.max(1, now() - startMs),
        image,
      };
    } catch (err) {
      if (!isTransientImageError(err)) {
        throw err;
      }
      fallbackReason = redactSecrets(err?.message || 'Nano Banana 3 transient failure');
    }

    const remainingMs = deadlineMs - now();
    if (remainingMs < 200) {
      const timeoutErr = new Error(
        `Image generation timed out after ${Math.round(totalTimeoutMs / 1000)}s across Nano Banana 3 and Nano Banana 2.`
      );
      timeoutErr.statusCode = 504;
      timeoutErr.code = 'TIMEOUT';
      throw timeoutErr;
    }

    const image = await invokeModel({
      modelId: IMAGE_FALLBACK_MODEL,
      fastPrompt: effectivePrompt,
      referenceImage,
      timeoutMs: Math.max(1, Math.min(remainingMs, totalTimeoutMs)),
    });
    return {
      model: IMAGE_FALLBACK_MODEL,
      displayName: 'Nano Banana 2',
      fallbackTriggered: true,
      fallbackReason,
      promptUsed: effectivePrompt,
      latencyMs: Math.max(1, now() - startMs),
      image,
    };
  }

  return {
    isConfigured,
    primaryModel: IMAGE_PRIMARY_MODEL,
    fallbackModel: IMAGE_FALLBACK_MODEL,
    totalTimeoutMs,
    generateImage,
  };
}
