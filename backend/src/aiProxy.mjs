import {
  createAiHealthTracker,
  createAiRouterService,
  normalizeProviderId,
} from './aiRouter.mjs';

const MAX_PROMPT_CHARS = 12_000;
const MAX_SYSTEM_CHARS = 4_000;
const MAX_HISTORY_TURNS = 16;
const MAX_HISTORY_TEXT_CHARS = 6_000;
const MAX_OUTPUT_TOKENS_CAP = 4_096;
const MAX_ATTACHMENT_BYTES = 4 * 1024 * 1024; // 4 MB decoded binary cap
const MAX_ATTACHMENT_BASE64_CHARS = Math.ceil((MAX_ATTACHMENT_BYTES * 4) / 3) + 64;
const ALLOWED_ATTACHMENT_MIME_TYPES = new Set([
  'image/jpeg',
  'image/png',
  'image/webp',
  'application/pdf',
]);
const ALLOWED_MODULES = new Set([
  'chat',
  'coding',
  'shopper',
  'research',
  'agent',
  'football_coach',
  'muse',
  'general',
]);
const ALLOWED_SURFACES = new Set(['', 'chat_completions', 'responses', 'messages']);
const BASE64_REGEX = /^[A-Za-z0-9+/]+={0,2}$/;

function hasValidAttachmentMagicBytes(mimeType, buf) {
  if (!Buffer.isBuffer(buf) || buf.length === 0) return false;
  switch (mimeType) {
    case 'image/jpeg':
      return buf.length >= 3 && buf[0] === 0xff && buf[1] === 0xd8 && buf[2] === 0xff;
    case 'image/png':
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
    case 'image/webp':
      return (
        buf.length >= 12 &&
        buf.subarray(0, 4).toString('ascii') === 'RIFF' &&
        buf.subarray(8, 12).toString('ascii') === 'WEBP'
      );
    case 'application/pdf':
      return buf.length >= 5 && buf.subarray(0, 5).toString('ascii') === '%PDF-';
    default:
      return false;
  }
}

const DEFAULT_SYSTEM_INSTRUCTION =
  'You are Neon AI, a concise, accurate, and helpful assistant. Never claim a payment, booking, or external action succeeded unless confirmed by a tool response.';

export function validateAiChatRequest(body) {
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

  const systemInstruction = String(body.systemInstruction || '').trim().slice(0, MAX_SYSTEM_CHARS);
  const rawHistory = Array.isArray(body.history) ? body.history : [];
  const history = [];
  for (const item of rawHistory.slice(-MAX_HISTORY_TURNS)) {
    if (!item || typeof item !== 'object') continue;
    const roleRaw = String(item.role || '').trim().toLowerCase();
    const role = roleRaw === 'model' || roleRaw === 'assistant' ? 'model' : 'user';
    const text = String(item.text || '').trim();
    if (!text) continue;
    history.push({ role, parts: [{ text: text.slice(0, MAX_HISTORY_TEXT_CHARS) }] });
  }

  let attachment = null;
  if (body.attachment !== undefined && body.attachment !== null) {
    if (typeof body.attachment !== 'object' || Array.isArray(body.attachment)) {
      return { error: 'attachment must be an object with mimeType and dataBase64.' };
    }
    const mimeType = String(body.attachment.mimeType || '').trim().toLowerCase();
    if (!ALLOWED_ATTACHMENT_MIME_TYPES.has(mimeType)) {
      return {
        error: 'attachment mimeType must be image/jpeg, image/png, image/webp, or application/pdf.',
      };
    }
    const dataBase64 = String(body.attachment.dataBase64 || '').replace(/\s+/g, '');
    if (!dataBase64 || dataBase64.length > MAX_ATTACHMENT_BASE64_CHARS || !BASE64_REGEX.test(dataBase64)) {
      return { error: 'attachment dataBase64 is invalid or exceeds the 4 MB limit.' };
    }
    const decodedBuf = Buffer.from(dataBase64, 'base64');
    if (decodedBuf.byteLength <= 0 || decodedBuf.byteLength > MAX_ATTACHMENT_BYTES) {
      return { error: 'attachment exceeds the 4 MB decoded size limit.' };
    }
    if (!hasValidAttachmentMagicBytes(mimeType, decodedBuf)) {
      return { error: 'attachment content does not match the declared mimeType.' };
    }
    attachment = { mimeType, dataBase64 };
  }

  const rawResponseMime = String(body.responseMimeType || '').trim().toLowerCase();
  const responseMimeType = rawResponseMime === 'application/json' ? 'application/json' : '';

  const rawMaxTokens = Number.parseInt(String(body.maxOutputTokens ?? '1536'), 10);
  const maxOutputTokens = Number.isFinite(rawMaxTokens)
    ? Math.max(64, Math.min(rawMaxTokens, MAX_OUTPUT_TOKENS_CAP))
    : 1536;

  const rawTemp = Number(body.temperature);
  const temperature = Number.isFinite(rawTemp)
    ? Math.max(0, Math.min(rawTemp, 1.5))
    : 0.7;

  const rawModule = String(body.module || 'chat').trim().toLowerCase();
  const moduleName = ALLOWED_MODULES.has(rawModule) ? rawModule : 'chat';

  const rawProvider = String(body.provider || body.preferredProvider || '').trim().toLowerCase();
  let provider = '';
  if (rawProvider && rawProvider !== 'auto') {
    provider = normalizeProviderId(rawProvider);
    if (!provider) {
      return {
        error: 'provider must be one of: auto, gemini, openai, grok, meta_ai, groq, claude.',
      };
    }
  }

  const rawModel = String(body.model || body.preferredModel || '').trim();
  if (rawModel && (rawModel.length > 120 || !/^[a-zA-Z0-9._:/-]+$/.test(rawModel))) {
    return { error: 'model identifier contains invalid characters or exceeds 120 characters.' };
  }

  const routingMode = String(body.routingMode || 'auto').trim().toLowerCase() === 'manual'
    ? 'manual'
    : 'auto';
  const allowFallback = body.allowFallback !== false;

  const apiSurface = String(body.apiSurface || '').trim().toLowerCase();
  if (!ALLOWED_SURFACES.has(apiSurface)) {
    return { error: 'apiSurface must be chat_completions, responses, or messages.' };
  }

  const previousResponseId = String(body.previousResponseId || '').trim().slice(0, 128);
  const preferResponses = body.preferResponses === true;
  const stream = body.stream === true;

  return {
    value: {
      prompt,
      systemInstruction: systemInstruction || DEFAULT_SYSTEM_INSTRUCTION,
      history,
      attachment,
      responseMimeType,
      maxOutputTokens,
      temperature,
      module: moduleName,
      provider,
      model: rawModel,
      routingMode,
      allowFallback,
      apiSurface,
      previousResponseId,
      preferResponses,
      stream,
    },
  };
}

/**
 * Authenticated server-side Six-Provider AI Proxy with automatic sequential fallback,
 * health metrics, circuit breakers, and strict quota preservation.
 */
export function createAiChatProxyService({
  aiConfig,
  fetchImpl = globalThis.fetch,
  healthTracker = createAiHealthTracker(),
  timeoutMs = 25_000,
  now = () => Date.now(),
}) {
  const effectiveConfig =
    timeoutMs && !aiConfig?.requestTimeoutMs
      ? { ...(aiConfig || {}), requestTimeoutMs: timeoutMs }
      : aiConfig;

  const router = createAiRouterService({
    aiConfig: effectiveConfig,
    fetchImpl,
    healthTracker,
    now,
  });

  return {
    isConfigured: router.isConfigured(),
    generateReply: router.generateReply,
    generateStream: router.generateStream,
    getCatalogAndHealth: router.getCatalogAndHealth,
    getConfiguredMap: router.getConfiguredMap,
    healthTracker,
  };
}
