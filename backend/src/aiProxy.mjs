import { redactSecrets } from './crypto.mjs';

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
const BASE64_REGEX = /^[A-Za-z0-9+/]+={0,2}$/;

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
    const decodedBytes = Buffer.from(dataBase64, 'base64').byteLength;
    if (decodedBytes <= 0 || decodedBytes > MAX_ATTACHMENT_BYTES) {
      return { error: 'attachment exceeds the 4 MB decoded size limit.' };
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
    },
  };
}

/**
 * Authenticated server-side Gemini multimodal chat & specialist proxy.
 * Keeps provider credentials strictly on the server so quota enforcement is authoritative.
 */
export function createAiChatProxyService({
  aiConfig,
  fetchImpl = globalThis.fetch,
  timeoutMs = 25_000,
}) {
  const isConfigured = Boolean(aiConfig?.geminiApiKey);

  async function generateReply({
    prompt,
    systemInstruction,
    history,
    attachment = null,
    responseMimeType = '',
    maxOutputTokens,
    temperature,
  }) {
    if (!isConfigured) {
      const err = new Error('GEMINI_API_KEY is not configured on the backend server.');
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }

    const model = String(aiConfig.geminiModel || 'gemini-3.5-flash-lite').trim();
    const endpoint = `${aiConfig.geminiBaseUrl}/v1beta/models/${encodeURIComponent(model)}:generateContent`;
    const isGemini25 = model.toLowerCase().startsWith('gemini-2.5');
    const userParts = [];
    if (attachment) {
      userParts.push({
        inlineData: {
          mimeType: attachment.mimeType,
          data: attachment.dataBase64,
        },
      });
    }
    userParts.push({ text: prompt });

    const contents = [
      ...history,
      { role: 'user', parts: userParts },
    ];

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    let data;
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
          systemInstruction: { parts: [{ text: systemInstruction || DEFAULT_SYSTEM_INSTRUCTION }] },
          contents,
          generationConfig: {
            maxOutputTokens,
            temperature,
            ...(responseMimeType ? { responseMimeType } : {}),
            ...(isGemini25 ? { thinkingConfig: { thinkingBudget: 0 } } : {}),
          },
        }),
      });
      const text = await response.text();
      try {
        data = text ? JSON.parse(text) : null;
      } catch {
        data = null;
      }
      if (!response.ok) {
        const msg = redactSecrets(
          data?.error?.message || `Gemini proxy request failed (HTTP ${response.status}).`
        );
        const err = new Error(msg);
        err.statusCode = response.status >= 400 && response.status < 500 ? 400 : 502;
        throw err;
      }
    } catch (err) {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error('Backend AI request timed out.');
        timeoutErr.statusCode = 504;
        throw timeoutErr;
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }

    const reply = (data?.candidates?.[0]?.content?.parts || [])
      .filter((p) => p && !p.thought && typeof p.text === 'string')
      .map((p) => p.text)
      .join('')
      .trim();

    if (!reply) {
      const err = new Error('Backend AI returned an empty response.');
      err.statusCode = 502;
      throw err;
    }

    return {
      source: 'backend_gemini',
      model,
      text: reply,
    };
  }

  return {
    isConfigured,
    generateReply,
  };
}
