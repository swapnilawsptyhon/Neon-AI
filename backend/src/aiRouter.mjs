import { redactSecrets } from './crypto.mjs';

export const PROVIDER_ORDER_DEFAULT = Object.freeze([
  'gemini',
  'openai',
  'grok',
  'meta_ai',
  'groq',
  'claude',
]);

export const META_MUSE_MODELS = Object.freeze([
  Object.freeze({
    id: 'muse-spark-1.3',
    family: 'Muse Spark',
    description: 'Latest Meta Model API flagship multimodal & reasoning model',
    supportsResponsesApi: true,
    defaultSurface: 'responses',
  }),
  Object.freeze({
    id: 'muse-spark-1.2',
    family: 'Muse Spark',
    description: 'Previous-generation Muse Spark reasoning model',
    supportsResponsesApi: true,
    defaultSurface: 'responses',
  }),
  Object.freeze({
    id: 'muse-spark-1.1',
    family: 'Muse Spark',
    description: 'Muse Spark 1.1 multimodal reasoning model',
    supportsResponsesApi: true,
    defaultSurface: 'responses',
  }),
  Object.freeze({
    id: 'muse-wonder-1.0',
    family: 'Muse Wonder',
    description: 'Meta Model API creative & exploration model',
    supportsResponsesApi: true,
    defaultSurface: 'chat_completions',
  }),
  Object.freeze({
    id: 'muse-ember-1.1',
    family: 'Muse Ember',
    description: 'Fast lightweight Meta Model API model',
    supportsResponsesApi: true,
    defaultSurface: 'chat_completions',
  }),
  Object.freeze({
    id: 'muse-ember-1.0',
    family: 'Muse Ember',
    description: 'Initial lightweight Meta Model API model',
    supportsResponsesApi: true,
    defaultSurface: 'chat_completions',
  }),
]);

export const PROVIDER_METADATA = Object.freeze({
  gemini: Object.freeze({
    id: 'gemini',
    name: 'Gemini',
    developer: 'Google',
    officialUrl: 'https://gemini.google.com/',
    defaultModel: 'gemini-3.5-flash-lite',
    authMethod: 'header:x-goog-api-key',
    recommendedModels: ['gemini-3.5-flash-lite', 'gemini-2.5-flash', 'gemini-2.5-pro'],
  }),
  openai: Object.freeze({
    id: 'openai',
    name: 'ChatGPT (OpenAI)',
    developer: 'OpenAI',
    officialUrl: 'https://chatgpt.com/',
    defaultModel: 'gpt-4o-mini',
    authMethod: 'header:Authorization Bearer',
    recommendedModels: ['gpt-4o-mini', 'gpt-4.1-mini', 'gpt-5'],
  }),
  grok: Object.freeze({
    id: 'grok',
    name: 'Grok',
    developer: 'xAI',
    officialUrl: 'https://grok.com/',
    defaultModel: 'grok-3-mini',
    authMethod: 'header:Authorization Bearer',
    recommendedModels: ['grok-3-mini', 'grok-4.3', 'grok-4.7'],
  }),
  meta_ai: Object.freeze({
    id: 'meta_ai',
    name: 'Meta Model API (Muse)',
    developer: 'Meta',
    officialUrl: 'https://www.meta.ai/',
    defaultModel: 'muse-spark-1.3',
    authMethod: 'header:Authorization Bearer (MODEL_API_KEY)',
    recommendedModels: META_MUSE_MODELS.map((m) => m.id),
  }),
  groq: Object.freeze({
    id: 'groq',
    name: 'Groq',
    developer: 'Groq',
    officialUrl: 'https://console.groq.com/',
    defaultModel: 'llama-3.3-70b-versatile',
    authMethod: 'header:Authorization Bearer (GROQ_API_KEY)',
    recommendedModels: ['llama-3.3-70b-versatile', 'llama-3.1-8b-instant'],
  }),
  claude: Object.freeze({
    id: 'claude',
    name: 'Claude',
    developer: 'Anthropic',
    officialUrl: 'https://claude.ai/',
    defaultModel: 'claude-sonnet-4-20250514',
    authMethod: 'header:x-api-key + anthropic-version',
    recommendedModels: [
      'claude-sonnet-4-20250514',
      'claude-sonnet-5-6',
      'claude-opus-5-6',
      'claude-fable-5-2',
      'claude-haiku-5-5',
    ],
  }),
});

export function normalizeProviderId(raw) {
  const clean = String(raw || '').trim().toLowerCase();
  if (!clean || clean === 'auto') return '';
  if (clean === 'chatgpt' || clean === 'gpt' || clean === 'openai') return 'openai';
  if (clean === 'gemini' || clean === 'google') return 'gemini';
  if (clean === 'grok' || clean === 'xai') return 'grok';
  if (clean === 'meta' || clean === 'meta_ai' || clean === 'muse' || clean === 'meta_muse') {
    return 'meta_ai';
  }
  if (clean === 'groq') return 'groq';
  if (clean === 'claude' || clean === 'anthropic') return 'claude';
  return '';
}

function normalizeModelOverride(providerId, requestedModel, configuredDefault) {
  const clean = String(requestedModel || '').trim();
  if (!clean) return configuredDefault;
  if (clean.length > 120 || !/^[a-zA-Z0-9._:/-]+$/.test(clean)) {
    return configuredDefault;
  }
  // Keep provider isolation: avoid accidentally sending another vendor's model slug
  const lower = clean.toLowerCase();
  if (providerId === 'gemini' && !lower.startsWith('gemini')) return configuredDefault;
  if (providerId === 'openai' && !(lower.startsWith('gpt') || lower.startsWith('o1') || lower.startsWith('o3') || lower.startsWith('o4'))) {
    return configuredDefault;
  }
  if (providerId === 'grok' && !lower.startsWith('grok')) return configuredDefault;
  if (providerId === 'meta_ai' && !(lower.startsWith('muse-') || lower.startsWith('llama'))) {
    return configuredDefault;
  }
  if (providerId === 'claude' && !lower.startsWith('claude')) return configuredDefault;
  return clean;
}

function joinEndpoint(baseUrl, pathSuffix) {
  const base = String(baseUrl || '').trim().replace(/\/+$/, '');
  const cleanSuffix = String(pathSuffix || '').replace(/^\/+/, '');
  if (!base) return `/${cleanSuffix}`;
  if (cleanSuffix.startsWith('v1/') && base.endsWith('/v1')) {
    return `${base}/${cleanSuffix.slice(3)}`;
  }
  if (cleanSuffix.startsWith('openai/v1/') && base.endsWith('/openai/v1')) {
    return `${base}/${cleanSuffix.slice('openai/v1/'.length)}`;
  }
  return `${base}/${cleanSuffix}`;
}

export function classifyProviderError({ statusCode = 0, errorCode = '', message = '', retryAfterSeconds = 0, name = '' } = {}) {
  const lowerMsg = String(message || '').toLowerCase();
  const lowerCode = String(errorCode || '').toLowerCase();

  if (
    lowerCode === 'safety_refusal' ||
    lowerCode === 'content_filter' ||
    lowerMsg.includes('safety policy') ||
    lowerMsg.includes('safety refusal') ||
    lowerMsg.includes('content_filter')
  ) {
    return {
      category: 'SAFETY_REFUSAL',
      statusCode: 422,
      retryable: false,
      allowFallback: false,
      countCircuitFailure: false,
    };
  }

  if (
    statusCode === 400 &&
    !lowerMsg.includes('rate limit') &&
    !lowerMsg.includes('overloaded') &&
    !lowerMsg.includes('temporarily')
  ) {
    return {
      category: 'INVALID_USER_INPUT',
      statusCode: 400,
      retryable: false,
      allowFallback: false,
      countCircuitFailure: false,
    };
  }

  if (name === 'AbortError' || statusCode === 408 || statusCode === 504 || lowerMsg.includes('timed out')) {
    return {
      category: 'PROVIDER_TIMEOUT',
      statusCode: 504,
      retryable: true,
      allowFallback: true,
      countCircuitFailure: true,
    };
  }

  if (statusCode === 429 || lowerCode === 'upstream_rate_limit' || lowerCode === 'rate_limit_exceeded') {
    return {
      category: 'PROVIDER_RATE_LIMIT',
      statusCode: 429,
      retryable: true,
      allowFallback: true,
      countCircuitFailure: true,
      retryAfterSeconds,
    };
  }

  if (statusCode === 401 || statusCode === 403 || lowerCode === 'authentication_error' || lowerCode === 'invalid_api_key') {
    return {
      category: 'PROVIDER_AUTH_FAILED',
      statusCode: 502,
      retryable: false,
      allowFallback: true,
      countCircuitFailure: true,
    };
  }

  if (statusCode >= 500 || statusCode === 0) {
    return {
      category: statusCode === 0 ? 'PROVIDER_NETWORK_ERROR' : 'PROVIDER_HTTP_5XX',
      statusCode: 502,
      retryable: true,
      allowFallback: true,
      countCircuitFailure: true,
    };
  }

  if (statusCode === 404 || statusCode === 422) {
    return {
      category: 'PROVIDER_UNSUPPORTED_OR_NOT_FOUND',
      statusCode: 502,
      retryable: false,
      allowFallback: true,
      countCircuitFailure: true,
    };
  }

  return {
    category: 'PROVIDER_ERROR',
    statusCode: 502,
    retryable: false,
    allowFallback: true,
    countCircuitFailure: true,
  };
}

function toOpenAiMessages({ prompt, systemInstruction, history = [], attachment = null, allowName = false }) {
  const messages = [];
  if (systemInstruction) {
    messages.push({ role: 'system', content: systemInstruction });
  }
  for (const turn of history) {
    const role = turn.role === 'model' || turn.role === 'assistant' ? 'assistant' : 'user';
    const text = (turn.parts || [])
      .map((p) => (typeof p?.text === 'string' ? p.text : ''))
      .filter(Boolean)
      .join('\n')
      .trim() || String(turn.text || '').trim();
    if (!text) continue;
    const msg = { role, content: text };
    if (allowName && turn.name) msg.name = String(turn.name).slice(0, 64);
    messages.push(msg);
  }
  if (attachment && attachment.mimeType?.startsWith('image/') && attachment.dataBase64) {
    messages.push({
      role: 'user',
      content: [
        { type: 'text', text: prompt },
        {
          type: 'image_url',
          image_url: { url: `data:${attachment.mimeType};base64,${attachment.dataBase64}` },
        },
      ],
    });
  } else {
    messages.push({ role: 'user', content: prompt });
  }
  return messages;
}

function toAnthropicMessages({ prompt, history = [], attachment = null }) {
  const messages = [];
  for (const turn of history) {
    const role = turn.role === 'model' || turn.role === 'assistant' ? 'assistant' : 'user';
    const text = (turn.parts || [])
      .map((p) => (typeof p?.text === 'string' ? p.text : ''))
      .filter(Boolean)
      .join('\n')
      .trim() || String(turn.text || '').trim();
    if (!text) continue;
    messages.push({ role, content: text });
  }
  if (attachment && attachment.mimeType && attachment.dataBase64) {
    if (attachment.mimeType === 'application/pdf') {
      messages.push({
        role: 'user',
        content: [
          {
            type: 'document',
            source: {
              type: 'base64',
              media_type: 'application/pdf',
              data: attachment.dataBase64,
            },
          },
          { type: 'text', text: prompt },
        ],
      });
    } else if (attachment.mimeType.startsWith('image/')) {
      messages.push({
        role: 'user',
        content: [
          {
            type: 'image',
            source: {
              type: 'base64',
              media_type: attachment.mimeType,
              data: attachment.dataBase64,
            },
          },
          { type: 'text', text: prompt },
        ],
      });
    } else {
      messages.push({ role: 'user', content: prompt });
    }
  } else {
    messages.push({ role: 'user', content: prompt });
  }
  return messages;
}

function toResponsesInput({ prompt, history = [] }) {
  const items = [];
  for (const turn of history) {
    const role = turn.role === 'model' || turn.role === 'assistant' ? 'assistant' : 'user';
    const text = (turn.parts || [])
      .map((p) => (typeof p?.text === 'string' ? p.text : ''))
      .filter(Boolean)
      .join('\n')
      .trim() || String(turn.text || '').trim();
    if (!text) continue;
    items.push({ role, content: text });
  }
  items.push({ role: 'user', content: prompt });
  return items;
}

function extractResponsesApiResult(data, fallbackModel) {
  let text = '';
  if (typeof data?.output_text === 'string' && data.output_text.trim()) {
    text = data.output_text.trim();
  } else if (Array.isArray(data?.output)) {
    const parts = [];
    for (const item of data.output) {
      if (item?.type === 'message' && Array.isArray(item.content)) {
        for (const c of item.content) {
          if (c?.type === 'refusal' && c.refusal) {
            const err = new Error(redactSecrets(String(c.refusal)));
            err.code = 'SAFETY_REFUSAL';
            err.statusCode = 422;
            throw err;
          }
          if ((c?.type === 'output_text' || c?.type === 'text') && typeof c.text === 'string') {
            parts.push(c.text);
          }
        }
      } else if (typeof item?.text === 'string') {
        parts.push(item.text);
      }
    }
    text = parts.join('\n').trim();
  }
  const toolCalls = Array.isArray(data?.output)
    ? data.output.filter((i) => i?.type === 'function_call').map((i) => ({
        id: i.call_id || i.id || '',
        name: i.name || '',
        arguments: i.arguments || '',
      }))
    : [];
  const usage = data?.usage
    ? {
        inputTokens: Number(data.usage.input_tokens || 0),
        outputTokens: Number(data.usage.output_tokens || 0),
        totalTokens: Number(
          data.usage.total_tokens ||
            Number(data.usage.input_tokens || 0) + Number(data.usage.output_tokens || 0)
        ),
      }
    : null;
  return {
    text,
    model: String(data?.model || fallbackModel),
    responseId: String(data?.id || ''),
    finishReason: String(data?.status || 'completed'),
    toolCalls,
    usage,
  };
}

function buildProviderAdapters(aiConfig) {
  const grokConfigured = Boolean(aiConfig?.grokApiKey);
  const claudeConfigured = Boolean(aiConfig?.claudeApiKey);
  const openaiConfigured = Boolean(aiConfig?.openaiApiKey);
  const metaConfigured = Boolean(aiConfig?.metaApiKey);
  const groqConfigured = Boolean(aiConfig?.groqApiKey);
  const geminiConfigured = Boolean(aiConfig?.geminiApiKey);

  const geminiAdapter = {
    id: 'gemini',
    name: PROVIDER_METADATA.gemini.name,
    developer: PROVIDER_METADATA.gemini.developer,
    officialUrl: PROVIDER_METADATA.gemini.officialUrl,
    configured: geminiConfigured,
    defaultModel: String(aiConfig?.geminiModel || PROVIDER_METADATA.gemini.defaultModel).trim(),
    authMethod: PROVIDER_METADATA.gemini.authMethod,
    supportsStreaming: true,
    buildHttpRequest(req, { stream = false } = {}) {
      const model = normalizeModelOverride('gemini', req.model, geminiAdapter.defaultModel);
      const action = stream ? 'streamGenerateContent?alt=sse' : 'generateContent';
      const url = joinEndpoint(
        aiConfig.geminiBaseUrl || 'https://generativelanguage.googleapis.com',
        `v1beta/models/${encodeURIComponent(model)}:${action}`
      );
      const isGemini25 = model.toLowerCase().startsWith('gemini-2.5');
      const userParts = [];
      if (req.attachment) {
        userParts.push({
          inlineData: {
            mimeType: req.attachment.mimeType,
            data: req.attachment.dataBase64,
          },
        });
      }
      userParts.push({ text: req.prompt });
      const contents = [
        ...(Array.isArray(req.history) ? req.history : []),
        { role: 'user', parts: userParts },
      ];
      return {
        model,
        url,
        method: 'POST',
        headers: {
          'x-goog-api-key': aiConfig.geminiApiKey,
          'Content-Type': 'application/json',
          Accept: stream ? 'text/event-stream' : 'application/json',
        },
        body: {
          systemInstruction: { parts: [{ text: req.systemInstruction }] },
          contents,
          generationConfig: {
            maxOutputTokens: req.maxOutputTokens,
            temperature: req.temperature,
            ...(req.responseMimeType ? { responseMimeType: req.responseMimeType } : {}),
            ...(isGemini25 ? { thinkingConfig: { thinkingBudget: 0 } } : {}),
          },
        },
      };
    },
    parseJsonResponse(data, model) {
      if (data?.promptFeedback?.blockReason) {
        const err = new Error(`Request blocked by Gemini safety policy (${data.promptFeedback.blockReason}).`);
        err.code = 'SAFETY_REFUSAL';
        err.statusCode = 422;
        throw err;
      }
      const candidate = data?.candidates?.[0];
      if (candidate?.finishReason === 'SAFETY' || candidate?.finishReason === 'RECITATION') {
        const err = new Error(`Gemini refused completion (${candidate.finishReason}).`);
        err.code = 'SAFETY_REFUSAL';
        err.statusCode = 422;
        throw err;
      }
      const text = (candidate?.content?.parts || [])
        .filter((p) => p && !p.thought && typeof p.text === 'string')
        .map((p) => p.text)
        .join('')
        .trim();
      if (!text) {
        const err = new Error('Gemini returned an empty response.');
        err.statusCode = 502;
        throw err;
      }
      const usageMeta = data?.usageMetadata;
      return {
        text,
        model: String(data?.modelVersion || model),
        finishReason: String(candidate?.finishReason || 'STOP'),
        usage: usageMeta
          ? {
              inputTokens: Number(usageMeta.promptTokenCount || 0),
              outputTokens: Number(usageMeta.candidatesTokenCount || 0),
              totalTokens: Number(usageMeta.totalTokenCount || 0),
            }
          : null,
      };
    },
    parseStreamChunk(parsedJson) {
      const parts = parsedJson?.candidates?.[0]?.content?.parts || [];
      return parts
        .filter((p) => p && !p.thought && typeof p.text === 'string')
        .map((p) => p.text)
        .join('');
    },
  };

  const openaiAdapter = {
    id: 'openai',
    name: PROVIDER_METADATA.openai.name,
    developer: PROVIDER_METADATA.openai.developer,
    officialUrl: PROVIDER_METADATA.openai.officialUrl,
    configured: openaiConfigured,
    defaultModel: String(aiConfig?.openaiModel || PROVIDER_METADATA.openai.defaultModel).trim(),
    authMethod: PROVIDER_METADATA.openai.authMethod,
    supportsStreaming: true,
    buildHttpRequest(req, { stream = false } = {}) {
      const model = normalizeModelOverride('openai', req.model, openaiAdapter.defaultModel);
      const useResponses = req.apiSurface === 'responses' || req.previousResponseId;
      const base = aiConfig.openaiBaseUrl || 'https://api.openai.com';
      if (useResponses) {
        return {
          model,
          apiSurface: 'responses',
          url: joinEndpoint(base, 'v1/responses'),
          method: 'POST',
          headers: {
            Authorization: `Bearer ${aiConfig.openaiApiKey}`,
            'Content-Type': 'application/json',
            Accept: stream ? 'text/event-stream' : 'application/json',
          },
          body: {
            model,
            instructions: req.systemInstruction,
            input: toResponsesInput({ prompt: req.prompt, history: req.history }),
            max_output_tokens: req.maxOutputTokens,
            ...(req.previousResponseId ? { previous_response_id: String(req.previousResponseId) } : {}),
            ...(stream ? { stream: true } : {}),
          },
        };
      }
      return {
        model,
        apiSurface: 'chat_completions',
        url: joinEndpoint(base, 'v1/chat/completions'),
        method: 'POST',
        headers: {
          Authorization: `Bearer ${aiConfig.openaiApiKey}`,
          'Content-Type': 'application/json',
          Accept: stream ? 'text/event-stream' : 'application/json',
        },
        body: {
          model,
          max_tokens: req.maxOutputTokens,
          temperature: req.temperature,
          messages: toOpenAiMessages({
            prompt: req.prompt,
            systemInstruction: req.systemInstruction,
            history: req.history,
            attachment: req.attachment,
          }),
          ...(req.responseMimeType === 'application/json' ? { response_format: { type: 'json_object' } } : {}),
          ...(stream ? { stream: true } : {}),
        },
      };
    },
    parseJsonResponse(data, model, reqInfo = {}) {
      if (reqInfo.apiSurface === 'responses') {
        const parsed = extractResponsesApiResult(data, model);
        if (!parsed.text && parsed.toolCalls.length === 0) {
          const err = new Error('OpenAI Responses API returned an empty response.');
          err.statusCode = 502;
          throw err;
        }
        return parsed;
      }
      const msg = data?.choices?.[0]?.message;
      if (msg?.refusal) {
        const err = new Error(redactSecrets(String(msg.refusal)));
        err.code = 'SAFETY_REFUSAL';
        err.statusCode = 422;
        throw err;
      }
      if (data?.choices?.[0]?.finish_reason === 'content_filter') {
        const err = new Error('OpenAI content filter blocked completion.');
        err.code = 'SAFETY_REFUSAL';
        err.statusCode = 422;
        throw err;
      }
      const text = String(msg?.content || '').trim();
      const toolCalls = Array.isArray(msg?.tool_calls) ? msg.tool_calls : [];
      if (!text && toolCalls.length === 0) {
        const err = new Error('OpenAI returned an empty response.');
        err.statusCode = 502;
        throw err;
      }
      const u = data?.usage;
      return {
        text,
        model: String(data?.model || model),
        finishReason: String(data?.choices?.[0]?.finish_reason || 'stop'),
        ...(toolCalls.length > 0 ? { toolCalls } : {}),
        usage: u
          ? {
              inputTokens: Number(u.prompt_tokens || 0),
              outputTokens: Number(u.completion_tokens || 0),
              totalTokens: Number(u.total_tokens || 0),
            }
          : null,
      };
    },
    parseStreamChunk(parsedJson) {
      if (typeof parsedJson?.delta === 'string') return parsedJson.delta;
      return String(parsedJson?.choices?.[0]?.delta?.content || '');
    },
  };

  const grokAdapter = {
    id: 'grok',
    name: PROVIDER_METADATA.grok.name,
    developer: PROVIDER_METADATA.grok.developer,
    officialUrl: PROVIDER_METADATA.grok.officialUrl,
    configured: grokConfigured,
    defaultModel: String(aiConfig?.grokModel || PROVIDER_METADATA.grok.defaultModel).trim(),
    authMethod: PROVIDER_METADATA.grok.authMethod,
    supportsStreaming: true,
    buildHttpRequest(req, { stream = false } = {}) {
      const model = normalizeModelOverride('grok', req.model, grokAdapter.defaultModel);
      return {
        model,
        url: joinEndpoint(aiConfig.grokBaseUrl || 'https://api.x.ai', 'v1/chat/completions'),
        method: 'POST',
        headers: {
          Authorization: `Bearer ${aiConfig.grokApiKey}`,
          'Content-Type': 'application/json',
          Accept: stream ? 'text/event-stream' : 'application/json',
        },
        body: {
          model,
          max_tokens: req.maxOutputTokens,
          temperature: req.temperature,
          messages: toOpenAiMessages({
            prompt: req.prompt,
            systemInstruction: req.systemInstruction,
            history: req.history,
            attachment: req.attachment,
          }),
          ...(req.responseMimeType === 'application/json' ? { response_format: { type: 'json_object' } } : {}),
          ...(stream ? { stream: true } : {}),
        },
      };
    },
    parseJsonResponse(data, model) {
      const choice = data?.choices?.[0];
      if (choice?.finish_reason === 'content_filter') {
        const err = new Error('xAI Grok blocked completion for safety policy.');
        err.code = 'SAFETY_REFUSAL';
        err.statusCode = 422;
        throw err;
      }
      const text = String(choice?.message?.content || '').trim();
      if (!text) {
        const err = new Error('xAI Grok returned an empty response.');
        err.statusCode = 502;
        throw err;
      }
      const u = data?.usage;
      return {
        text,
        model: String(data?.model || model),
        finishReason: String(choice?.finish_reason || 'stop'),
        usage: u
          ? {
              inputTokens: Number(u.prompt_tokens || 0),
              outputTokens: Number(u.completion_tokens || 0),
              totalTokens: Number(u.total_tokens || 0),
            }
          : null,
      };
    },
    parseStreamChunk(parsedJson) {
      return String(parsedJson?.choices?.[0]?.delta?.content || '');
    },
  };

  const metaAdapter = {
    id: 'meta_ai',
    name: PROVIDER_METADATA.meta_ai.name,
    developer: PROVIDER_METADATA.meta_ai.developer,
    officialUrl: PROVIDER_METADATA.meta_ai.officialUrl,
    configured: metaConfigured,
    defaultModel: String(aiConfig?.metaModel || PROVIDER_METADATA.meta_ai.defaultModel).trim(),
    authMethod: PROVIDER_METADATA.meta_ai.authMethod,
    supportsStreaming: true,
    buildHttpRequest(req, { stream = false } = {}) {
      const model = normalizeModelOverride('meta_ai', req.model, metaAdapter.defaultModel);
      const base = aiConfig.metaBaseUrl || 'https://api.meta.ai';
      const isMuse = model.toLowerCase().startsWith('muse-');
      const requestedSurface = String(req.apiSurface || '').trim().toLowerCase();
      const surface =
        requestedSurface === 'responses' || requestedSurface === 'messages' || requestedSurface === 'chat_completions'
          ? requestedSurface
          : req.previousResponseId || (isMuse && Array.isArray(req.history) && req.history.length > 0 && req.preferResponses)
            ? 'responses'
            : 'chat_completions';

      const baseHeaders = {
        Authorization: `Bearer ${aiConfig.metaApiKey}`,
        'Content-Type': 'application/json',
        Accept: stream ? 'text/event-stream' : 'application/json',
      };

      if (surface === 'responses') {
        return {
          model,
          apiSurface: 'responses',
          url: joinEndpoint(base, 'v1/responses'),
          method: 'POST',
          headers: baseHeaders,
          body: {
            model,
            instructions: req.systemInstruction,
            input: toResponsesInput({ prompt: req.prompt, history: req.history }),
            max_output_tokens: req.maxOutputTokens,
            ...(req.previousResponseId ? { previous_response_id: String(req.previousResponseId) } : {}),
            ...(stream ? { stream: true } : {}),
          },
        };
      }

      if (surface === 'messages') {
        return {
          model,
          apiSurface: 'messages',
          url: joinEndpoint(base, 'v1/messages'),
          method: 'POST',
          headers: baseHeaders,
          body: {
            model,
            max_tokens: req.maxOutputTokens,
            system: req.systemInstruction,
            messages: toAnthropicMessages({
              prompt: req.prompt,
              history: req.history,
              attachment: req.attachment,
            }),
            ...(stream ? { stream: true } : {}),
          },
        };
      }

      // Note: Meta Muse Spark models run built-in reasoning and reject reasoning_effort='none',
      // stop, logit_bias, and logprobs with HTTP 400. Never send those unsupported params.
      const body = {
        model,
        max_tokens: req.maxOutputTokens,
        temperature: req.temperature,
        messages: toOpenAiMessages({
          prompt: req.prompt,
          systemInstruction: req.systemInstruction,
          history: req.history,
          attachment: req.attachment,
        }),
        ...(stream ? { stream: true } : {}),
      };
      if (req.responseMimeType === 'application/json' && !isMuse) {
        body.response_format = { type: 'json_object' };
      }
      return {
        model,
        apiSurface: 'chat_completions',
        url: joinEndpoint(base, 'v1/chat/completions'),
        method: 'POST',
        headers: baseHeaders,
        body,
      };
    },
    parseJsonResponse(data, model, reqInfo = {}) {
      if (reqInfo.apiSurface === 'responses') {
        const parsed = extractResponsesApiResult(data, model);
        if (!parsed.text && parsed.toolCalls.length === 0) {
          const err = new Error('Meta Model API Responses returned an empty response.');
          err.statusCode = 502;
          throw err;
        }
        return parsed;
      }
      if (reqInfo.apiSurface === 'messages') {
        const parts = Array.isArray(data?.content) ? data.content : [];
        const text = parts
          .filter((p) => p && p.type === 'text' && typeof p.text === 'string')
          .map((p) => p.text)
          .join('\n')
          .trim();
        if (!text) {
          const err = new Error('Meta Model API Messages returned an empty response.');
          err.statusCode = 502;
          throw err;
        }
        return {
          text,
          model: String(data?.model || model),
          finishReason: String(data?.stop_reason || 'end_turn'),
          usage: data?.usage
            ? {
                inputTokens: Number(data.usage.input_tokens || 0),
                outputTokens: Number(data.usage.output_tokens || 0),
                totalTokens: Number(data.usage.input_tokens || 0) + Number(data.usage.output_tokens || 0),
              }
            : null,
        };
      }
      // Handle OpenAI-compat Chat Completions OR native Meta completion_message shape cleanly
      const nativeContent = data?.completion_message?.content;
      const nativeText =
        typeof nativeContent === 'string'
          ? nativeContent
          : typeof nativeContent?.text === 'string'
            ? nativeContent.text
            : '';
      const choiceText = data?.choices?.[0]?.message?.content;
      const text = String(choiceText || nativeText || '').trim();
      if (!text) {
        const err = new Error('Meta Model API returned an empty response.');
        err.statusCode = 502;
        throw err;
      }
      const u = data?.usage;
      return {
        text,
        model: String(data?.model || model),
        finishReason: String(data?.choices?.[0]?.finish_reason || data?.completion_message?.stop_reason || 'stop'),
        usage: u
          ? {
              inputTokens: Number(u.prompt_tokens ?? u.input_tokens ?? 0),
              outputTokens: Number(u.completion_tokens ?? u.output_tokens ?? 0),
              totalTokens: Number(
                u.total_tokens ?? Number(u.prompt_tokens ?? u.input_tokens ?? 0) + Number(u.completion_tokens ?? u.output_tokens ?? 0)
              ),
            }
          : null,
      };
    },
    parseStreamChunk(parsedJson) {
      if (typeof parsedJson?.delta === 'string') return parsedJson.delta;
      if (typeof parsedJson?.delta?.text === 'string') return parsedJson.delta.text;
      if (typeof parsedJson?.event?.delta?.text === 'string') return parsedJson.event.delta.text;
      return String(parsedJson?.choices?.[0]?.delta?.content || '');
    },
  };

  const groqAdapter = {
    id: 'groq',
    name: PROVIDER_METADATA.groq.name,
    developer: PROVIDER_METADATA.groq.developer,
    officialUrl: PROVIDER_METADATA.groq.officialUrl,
    configured: groqConfigured,
    defaultModel: String(aiConfig?.groqModel || PROVIDER_METADATA.groq.defaultModel).trim(),
    authMethod: PROVIDER_METADATA.groq.authMethod,
    supportsStreaming: true,
    buildHttpRequest(req, { stream = false } = {}) {
      const model = normalizeModelOverride('groq', req.model, groqAdapter.defaultModel);
      // Groq strictly rejects logprobs, top_logprobs, logit_bias, messages[].name, and n != 1.
      const clampedTemp = Math.max(0.0001, Math.min(Number(req.temperature ?? 0.7), 2.0));
      return {
        model,
        url: joinEndpoint(aiConfig.groqBaseUrl || 'https://api.groq.com', 'openai/v1/chat/completions'),
        method: 'POST',
        headers: {
          Authorization: `Bearer ${aiConfig.groqApiKey}`,
          'Content-Type': 'application/json',
          Accept: stream ? 'text/event-stream' : 'application/json',
        },
        body: {
          model,
          max_tokens: req.maxOutputTokens,
          temperature: Number.isFinite(clampedTemp) ? clampedTemp : 0.7,
          n: 1,
          messages: toOpenAiMessages({
            prompt: req.prompt,
            systemInstruction: req.systemInstruction,
            history: req.history,
            attachment: null, // Default llama-3.3-70b-versatile is text; avoid sending unsupported PDF/image payload blindly
            allowName: false,
          }),
          ...(req.responseMimeType === 'application/json' ? { response_format: { type: 'json_object' } } : {}),
          ...(stream ? { stream: true } : {}),
        },
      };
    },
    parseJsonResponse(data, model) {
      const choice = data?.choices?.[0];
      const text = String(choice?.message?.content || '').trim();
      if (!text) {
        const err = new Error('Groq returned an empty response.');
        err.statusCode = 502;
        throw err;
      }
      const u = data?.usage;
      return {
        text,
        model: String(data?.model || model),
        finishReason: String(choice?.finish_reason || 'stop'),
        usage: u
          ? {
              inputTokens: Number(u.prompt_tokens || 0),
              outputTokens: Number(u.completion_tokens || 0),
              totalTokens: Number(u.total_tokens || 0),
            }
          : null,
      };
    },
    parseStreamChunk(parsedJson) {
      return String(parsedJson?.choices?.[0]?.delta?.content || '');
    },
  };

  const claudeAdapter = {
    id: 'claude',
    name: PROVIDER_METADATA.claude.name,
    developer: PROVIDER_METADATA.claude.developer,
    officialUrl: PROVIDER_METADATA.claude.officialUrl,
    configured: claudeConfigured,
    defaultModel: String(aiConfig?.claudeModel || PROVIDER_METADATA.claude.defaultModel).trim(),
    authMethod: PROVIDER_METADATA.claude.authMethod,
    supportsStreaming: true,
    buildHttpRequest(req, { stream = false } = {}) {
      const model = normalizeModelOverride('claude', req.model, claudeAdapter.defaultModel);
      const version = String(aiConfig?.claudeVersion || '2026-10-21').trim() || '2026-10-21';
      return {
        model,
        url: joinEndpoint(aiConfig.claudeBaseUrl || 'https://api.anthropic.com', 'v1/messages'),
        method: 'POST',
        headers: {
          'x-api-key': aiConfig.claudeApiKey,
          'anthropic-version': version,
          'Content-Type': 'application/json',
          Accept: stream ? 'text/event-stream' : 'application/json',
        },
        body: {
          model,
          max_tokens: req.maxOutputTokens,
          system: req.systemInstruction,
          messages: toAnthropicMessages({
            prompt: req.prompt,
            history: req.history,
            attachment: req.attachment,
          }),
          ...(stream ? { stream: true } : {}),
        },
      };
    },
    parseJsonResponse(data, model) {
      if (data?.type === 'error') {
        const err = new Error(redactSecrets(data?.error?.message || 'Anthropic API error.'));
        err.code = data?.error?.type || 'ANTHROPIC_ERROR';
        err.statusCode = 502;
        throw err;
      }
      if (data?.stop_reason === 'refusal') {
        const err = new Error('Anthropic Claude declined this request under safety policies.');
        err.code = 'SAFETY_REFUSAL';
        err.statusCode = 422;
        throw err;
      }
      const parts = Array.isArray(data?.content) ? data.content : [];
      const text = parts
        .filter((p) => p && p.type === 'text' && typeof p.text === 'string')
        .map((p) => p.text)
        .join('\n')
        .trim();
      const toolCalls = parts
        .filter((p) => p && p.type === 'tool_use')
        .map((p) => ({
          id: p.id || '',
          name: p.name || '',
          input: p.input || {},
        }));
      if (!text && toolCalls.length === 0) {
        const err = new Error('Anthropic Claude returned an empty response.');
        err.statusCode = 502;
        throw err;
      }
      const u = data?.usage;
      return {
        text,
        model: String(data?.model || model),
        finishReason: String(data?.stop_reason || 'end_turn'),
        ...(toolCalls.length > 0 ? { toolCalls } : {}),
        usage: u
          ? {
              inputTokens: Number(u.input_tokens || 0),
              outputTokens: Number(u.output_tokens || 0),
              totalTokens: Number(u.input_tokens || 0) + Number(u.output_tokens || 0),
            }
          : null,
      };
    },
    parseStreamChunk(parsedJson) {
      if (parsedJson?.type === 'content_block_delta' && parsedJson?.delta?.type === 'text_delta') {
        return String(parsedJson.delta.text || '');
      }
      if (typeof parsedJson?.delta?.text === 'string') return parsedJson.delta.text;
      return '';
    },
  };

  return {
    gemini: geminiAdapter,
    openai: openaiAdapter,
    grok: grokAdapter,
    meta_ai: metaAdapter,
    groq: groqAdapter,
    claude: claudeAdapter,
  };
}

export function createAiHealthTracker({
  failureThreshold = 3,
  cooldownMs = 30_000,
  now = () => Date.now(),
} = {}) {
  const stats = new Map();
  for (const id of PROVIDER_ORDER_DEFAULT) {
    stats.set(id, {
      provider: id,
      successCount: 0,
      failureCount: 0,
      timeoutCount: 0,
      rateLimitCount: 0,
      fallbackUsedFromCount: 0,
      fallbackUsedToCount: 0,
      consecutiveFailures: 0,
      circuitState: 'closed', // 'closed' | 'open' | 'half_open'
      circuitOpenedAtMs: 0,
      cooldownUntilMs: 0,
      lastLatencyMs: 0,
      avgLatencyMs: 0,
      lastSuccessAtIso: '',
      lastFailureAtIso: '',
      lastErrorCategory: '',
      enabled: true,
    });
  }

  function getEntry(providerId) {
    return stats.get(providerId) || null;
  }

  function isCircuitOpen(providerId) {
    const entry = getEntry(providerId);
    if (!entry) return false;
    if (!entry.enabled) return true;
    if (entry.circuitState !== 'open') return false;
    const current = now();
    if (current >= entry.cooldownUntilMs) {
      entry.circuitState = 'half_open';
      return false;
    }
    return true;
  }

  function recordSuccess(providerId, latencyMs, { usedAsFallback = false } = {}) {
    const entry = getEntry(providerId);
    if (!entry) return;
    const prevTotal = entry.avgLatencyMs * entry.successCount;
    entry.successCount += 1;
    entry.consecutiveFailures = 0;
    entry.circuitState = 'closed';
    entry.cooldownUntilMs = 0;
    entry.lastLatencyMs = Math.max(0, Math.round(latencyMs));
    entry.avgLatencyMs = Math.round((prevTotal + entry.lastLatencyMs) / entry.successCount);
    entry.lastSuccessAtIso = new Date(now()).toISOString();
    if (usedAsFallback) entry.fallbackUsedToCount += 1;
  }

  function recordFailure(providerId, category, { countCircuit = true, triggeredFallback = false, retryAfterSeconds = 0 } = {}) {
    const entry = getEntry(providerId);
    if (!entry) return;
    entry.failureCount += 1;
    if (category === 'PROVIDER_TIMEOUT') entry.timeoutCount += 1;
    if (category === 'PROVIDER_RATE_LIMIT') entry.rateLimitCount += 1;
    if (triggeredFallback) entry.fallbackUsedFromCount += 1;
    entry.lastFailureAtIso = new Date(now()).toISOString();
    entry.lastErrorCategory = String(category || '');
    if (countCircuit) {
      entry.consecutiveFailures += 1;
      if (entry.consecutiveFailures >= failureThreshold || retryAfterSeconds >= 30) {
        entry.circuitState = 'open';
        entry.circuitOpenedAtMs = now();
        const waitMs = retryAfterSeconds > 0 ? Math.min(retryAfterSeconds * 1000, 300_000) : cooldownMs;
        entry.cooldownUntilMs = entry.circuitOpenedAtMs + waitMs;
      }
    }
  }

  function setEnabled(providerId, enabled) {
    const entry = getEntry(providerId);
    if (!entry) return false;
    entry.enabled = Boolean(enabled);
    if (enabled && entry.circuitState === 'open') {
      entry.circuitState = 'closed';
      entry.consecutiveFailures = 0;
      entry.cooldownUntilMs = 0;
    }
    return true;
  }

  function resetCircuit(providerId) {
    const targets = providerId ? [getEntry(providerId)].filter(Boolean) : Array.from(stats.values());
    for (const entry of targets) {
      entry.circuitState = 'closed';
      entry.consecutiveFailures = 0;
      entry.cooldownUntilMs = 0;
    }
    return targets.length > 0;
  }

  function getSnapshot(adapters = null) {
    const out = {};
    for (const [id, entry] of stats.entries()) {
      isCircuitOpen(id); // update half-open transition on read
      out[id] = {
        ...entry,
        configured: adapters ? Boolean(adapters[id]?.configured) : undefined,
        defaultModel: adapters ? adapters[id]?.defaultModel : undefined,
      };
    }
    return out;
  }

  return {
    isCircuitOpen,
    recordSuccess,
    recordFailure,
    setEnabled,
    resetCircuit,
    getSnapshot,
  };
}

export function createAiRouterService({
  aiConfig,
  fetchImpl = globalThis.fetch,
  healthTracker = createAiHealthTracker(),
  now = () => Date.now(),
} = {}) {
  const adapters = buildProviderAdapters(aiConfig);
  const timeoutMs = Number(aiConfig?.requestTimeoutMs) || 25_000;
  const maxRetries = Math.max(0, Math.min(Number(aiConfig?.maxRetries ?? 0), 3));
  const fallbackEnabled = aiConfig?.fallbackEnabled !== false;
  const priorityOrder = parsePriorityOrder(aiConfig?.providerPriority);

  function parsePriorityOrder(raw) {
    const items = Array.isArray(raw)
      ? raw
      : String(raw || '')
          .split(',')
          .map((s) => normalizeProviderId(s))
          .filter(Boolean);
    const unique = Array.from(new Set(items));
    for (const id of PROVIDER_ORDER_DEFAULT) {
      if (!unique.includes(id)) unique.push(id);
    }
    return unique;
  }

  function getConfiguredMap() {
    return {
      gemini: adapters.gemini.configured,
      openai: adapters.openai.configured,
      grok: adapters.grok.configured,
      meta_ai: adapters.meta_ai.configured,
      groq: adapters.groq.configured,
      claude: adapters.claude.configured,
    };
  }

  function isConfigured() {
    return Object.values(getConfiguredMap()).some(Boolean);
  }

  function buildExecutionPlan({ requestedProvider = '', allowFallback = fallbackEnabled } = {}) {
    const normalized = normalizeProviderId(requestedProvider);
    if (normalized) {
      const candidates = [normalized];
      if (allowFallback) {
        for (const id of priorityOrder) {
          if (id !== normalized) candidates.push(id);
        }
      }
      return {
        mode: 'manual',
        requestedProvider: normalized,
        candidates: candidates.filter((id) => adapters[id]?.configured),
        requestedConfigured: Boolean(adapters[normalized]?.configured),
      };
    }
    return {
      mode: 'auto',
      requestedProvider: '',
      candidates: priorityOrder.filter((id) => adapters[id]?.configured),
      requestedConfigured: true,
    };
  }

  async function executeSingleAttempt(adapter, req, { stream = false } = {}) {
    const httpSpec = adapter.buildHttpRequest(req, { stream });
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    const startMs = now();
    try {
      const response = await fetchImpl(httpSpec.url, {
        method: httpSpec.method,
        signal: controller.signal,
        headers: httpSpec.headers,
        body: JSON.stringify(httpSpec.body),
      });

      if (!response.ok) {
        const errText = await response.text().catch(() => '');
        let errJson = null;
        try {
          errJson = errText ? JSON.parse(errText) : null;
        } catch {
          errJson = null;
        }
        const retryAfter = Number.parseInt(String(response.headers?.get?.('retry-after') || ''), 10);
        const retryAfterSeconds = Number.isFinite(retryAfter) && retryAfter > 0 ? Math.min(retryAfter, 3600) : 0;
        const rawErrMsg =
          errJson?.error?.message ||
          errJson?.message ||
          `${adapter.name} returned HTTP ${response.status}.`;
        const classified = classifyProviderError({
          statusCode: response.status,
          errorCode: errJson?.error?.type || errJson?.error?.code || '',
          message: rawErrMsg,
          retryAfterSeconds,
        });
        const err = new Error(redactSecrets(rawErrMsg));
        err.statusCode = classified.statusCode;
        err.upstreamStatusCode = response.status;
        err.code = response.status === 429 ? 'UPSTREAM_RATE_LIMIT' : classified.category;
        err.classification = classified;
        if (retryAfterSeconds > 0) err.retryAfterSeconds = retryAfterSeconds;
        throw err;
      }

      if (stream) {
        return {
          response,
          httpSpec,
          startMs,
        };
      }

      const rawText = await response.text();
      let data = null;
      try {
        data = rawText ? JSON.parse(rawText) : null;
      } catch {
        data = null;
      }
      if (!data) {
        const err = new Error(`${adapter.name} returned non-JSON response.`);
        err.statusCode = 502;
        err.classification = classifyProviderError({ statusCode: 502, message: err.message });
        throw err;
      }
      const parsed = adapter.parseJsonResponse(data, httpSpec.model, httpSpec);
      return {
        ...parsed,
        latencyMs: Math.max(1, now() - startMs),
      };
    } catch (err) {
      if (err?.classification) throw err;
      const isTimeout = err?.name === 'AbortError';
      const classified = classifyProviderError({
        statusCode: isTimeout ? 504 : err?.statusCode || 0,
        errorCode: err?.code || '',
        message: err?.message || '',
        name: err?.name || '',
      });
      const wrapped = new Error(
        redactSecrets(isTimeout ? `${adapter.name} request timed out.` : err?.message || `${adapter.name} network failure.`)
      );
      wrapped.statusCode = classified.statusCode;
      wrapped.code = classified.category;
      wrapped.classification = classified;
      throw wrapped;
    } finally {
      clearTimeout(timer);
    }
  }

  async function generateReply(req) {
    const requestedProvider = normalizeProviderId(req.provider || req.preferredProvider || '');
    const allowFallback = req.routingMode === 'manual' && req.allowFallback === false ? false : fallbackEnabled;
    const plan = buildExecutionPlan({ requestedProvider, allowFallback });

    if (!isConfigured()) {
      const err = new Error('No AI providers are configured on the backend server (add GEMINI_API_KEY or another provider key).');
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }

    if (requestedProvider && !plan.requestedConfigured && !allowFallback) {
      const meta = PROVIDER_METADATA[requestedProvider];
      const err = new Error(`${meta?.name || requestedProvider} is not configured on the backend server.`);
      err.code = 'PROVIDER_NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }

    if (plan.candidates.length === 0) {
      const err = new Error('No eligible AI provider is currently configured.');
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }

    const attemptedProviders = [];
    const fallbackReasons = [];
    let lastError = null;
    const primaryTarget = requestedProvider || plan.candidates[0];

    for (let i = 0; i < plan.candidates.length; i += 1) {
      const providerId = plan.candidates[i];
      const adapter = adapters[providerId];
      if (!adapter || !adapter.configured) continue;

      if (healthTracker.isCircuitOpen(providerId)) {
        attemptedProviders.push({
          provider: providerId,
          status: 'skipped_circuit_open',
          reason: 'CIRCUIT_OPEN',
        });
        fallbackReasons.push(`${adapter.name}: circuit open`);
        continue;
      }

      const attemptsAllowed = 1 + maxRetries;
      for (let attempt = 0; attempt < attemptsAllowed; attempt += 1) {
        try {
          const result = await executeSingleAttempt(adapter, req, { stream: false });
          const usedFallback =
            attemptedProviders.some((a) => a.status !== 'ok') ||
            (Boolean(requestedProvider) && providerId !== requestedProvider);
          healthTracker.recordSuccess(providerId, result.latencyMs, { usedAsFallback: usedFallback });
          const fallbackReason =
            usedFallback && requestedProvider && !plan.requestedConfigured
              ? `${PROVIDER_METADATA[requestedProvider]?.name || requestedProvider} not configured; routed to ${adapter.name}`
              : fallbackReasons.length > 0
                ? fallbackReasons.join('; ')
                : null;
          return {
            ok: true,
            source: providerId === 'gemini' ? 'backend_gemini' : `backend_${providerId}`,
            provider: providerId,
            providerName: adapter.name,
            model: result.model,
            text: result.text,
            latencyMs: result.latencyMs,
            routingMode: plan.mode,
            requestedProvider: primaryTarget,
            fallbackUsed: usedFallback,
            fallbackReason,
            attemptedProviders: [
              ...attemptedProviders,
              { provider: providerId, model: result.model, status: 'ok', latencyMs: result.latencyMs },
            ],
            ...(result.usage ? { usage: result.usage } : {}),
            ...(result.toolCalls ? { toolCalls: result.toolCalls } : {}),
            ...(result.responseId ? { responseId: result.responseId } : {}),
            finishReason: result.finishReason || 'stop',
          };
        } catch (err) {
          lastError = err;
          const classification = err.classification || classifyProviderError({ statusCode: err.statusCode, message: err.message });
          const shouldRetrySameProvider =
            classification.retryable &&
            classification.category !== 'PROVIDER_RATE_LIMIT' &&
            attempt + 1 < attemptsAllowed;

          if (shouldRetrySameProvider) {
            continue;
          }

          const hasMoreCandidates = i + 1 < plan.candidates.length;
          const canFailOver = classification.allowFallback && allowFallback && hasMoreCandidates;
          healthTracker.recordFailure(providerId, classification.category, {
            countCircuit: classification.countCircuitFailure,
            triggeredFallback: canFailOver,
            retryAfterSeconds: err.retryAfterSeconds || 0,
          });
          attemptedProviders.push({
            provider: providerId,
            status: 'error',
            category: classification.category,
            statusCode: classification.statusCode,
            error: redactSecrets(err.message),
          });
          fallbackReasons.push(`${adapter.name}: ${classification.category}`);

          if (!classification.allowFallback || !canFailOver) {
            err.attemptedProviders = attemptedProviders;
            throw err;
          }
          break;
        }
      }
    }

    if (lastError) {
      lastError.attemptedProviders = attemptedProviders;
      throw lastError;
    }

    const unavailableErr = new Error('All eligible AI providers currently have open circuit breakers.');
    unavailableErr.statusCode = 503;
    unavailableErr.code = 'ALL_PROVIDERS_CIRCUIT_OPEN';
    unavailableErr.attemptedProviders = attemptedProviders;
    throw unavailableErr;
  }

  /**
   * Streams text chunks via onChunk({ delta, provider, providerName, model, fallbackUsed }).
   * Guarantee: If a failure happens BEFORE any chunk was emitted, fails over to the next provider.
   * Once ANY partial text chunk has been emitted, NEVER silently splices a second provider's answer.
   */
  async function generateStream(req, { onStart, onChunk } = {}) {
    const requestedProvider = normalizeProviderId(req.provider || req.preferredProvider || '');
    const allowFallback = req.routingMode === 'manual' && req.allowFallback === false ? false : fallbackEnabled;
    const plan = buildExecutionPlan({ requestedProvider, allowFallback });

    if (!isConfigured()) {
      const err = new Error('No AI providers are configured on the backend server.');
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }

    const attemptedProviders = [];
    const fallbackReasons = [];
    let lastError = null;
    let tokensEmitted = false;

    for (let i = 0; i < plan.candidates.length; i += 1) {
      const providerId = plan.candidates[i];
      const adapter = adapters[providerId];
      if (!adapter || !adapter.configured || healthTracker.isCircuitOpen(providerId)) {
        continue;
      }
      try {
        const { response, httpSpec, startMs } = await executeSingleAttempt(adapter, req, { stream: true });
        const usedFallback =
          attemptedProviders.length > 0 || (Boolean(requestedProvider) && providerId !== requestedProvider);
        if (onStart) {
          onStart({
            provider: providerId,
            providerName: adapter.name,
            model: httpSpec.model,
            fallbackUsed: usedFallback,
            fallbackReason: fallbackReasons.length > 0 ? fallbackReasons.join('; ') : null,
          });
        }

        const reader = response.body?.getReader?.();
        if (!reader) {
          throw new Error(`${adapter.name} stream body unavailable.`);
        }
        const decoder = new TextDecoder();
        let buffer = '';
        let fullText = '';

        while (true) {
          const { value, done } = await reader.read();
          if (done) break;
          buffer += decoder.decode(value, { stream: true });
          const lines = buffer.split(/\r?\n/);
          buffer = lines.pop() || '';
          for (const rawLine of lines) {
            const line = rawLine.trim();
            if (!line) continue;
            const jsonPayload = line.startsWith('data:') ? line.slice(5).trim() : line;
            if (!jsonPayload || jsonPayload === '[DONE]') continue;
            let parsed = null;
            try {
              parsed = JSON.parse(jsonPayload);
            } catch {
              continue;
            }
            const delta = adapter.parseStreamChunk(parsed);
            if (delta) {
              tokensEmitted = true;
              fullText += delta;
              if (onChunk) onChunk({ delta, provider: providerId, model: httpSpec.model });
            }
          }
        }

        if (!fullText.trim()) {
          const emptyErr = new Error(`${adapter.name} stream ended without output.`);
          emptyErr.statusCode = 502;
          emptyErr.classification = classifyProviderError({ statusCode: 502, message: emptyErr.message });
          throw emptyErr;
        }

        const latencyMs = Math.max(1, now() - startMs);
        healthTracker.recordSuccess(providerId, latencyMs, { usedAsFallback: usedFallback });
        return {
          ok: true,
          provider: providerId,
          providerName: adapter.name,
          model: httpSpec.model,
          text: fullText,
          latencyMs,
          fallbackUsed: usedFallback,
          fallbackReason: fallbackReasons.length > 0 ? fallbackReasons.join('; ') : null,
          attemptedProviders: [
            ...attemptedProviders,
            { provider: providerId, model: httpSpec.model, status: 'ok', latencyMs },
          ],
        };
      } catch (err) {
        lastError = err;
        const classification =
          err.classification || classifyProviderError({ statusCode: err.statusCode, message: err.message });
        healthTracker.recordFailure(providerId, classification.category, {
          countCircuit: classification.countCircuitFailure,
          triggeredFallback: !tokensEmitted && allowFallback && i + 1 < plan.candidates.length,
          retryAfterSeconds: err.retryAfterSeconds || 0,
        });
        attemptedProviders.push({
          provider: providerId,
          status: 'error',
          category: classification.category,
          error: redactSecrets(err.message),
        });
        fallbackReasons.push(`${adapter.name}: ${classification.category}`);
        if (tokensEmitted) {
          err.streamInterrupted = true;
          err.attemptedProviders = attemptedProviders;
          throw err;
        }
        if (!classification.allowFallback || !allowFallback) {
          err.attemptedProviders = attemptedProviders;
          throw err;
        }
      }
    }

    if (lastError) {
      lastError.attemptedProviders = attemptedProviders;
      throw lastError;
    }
    const unavailableErr = new Error('All eligible AI providers unavailable for streaming.');
    unavailableErr.statusCode = 503;
    throw unavailableErr;
  }

  function getCatalogAndHealth() {
    const health = healthTracker.getSnapshot(adapters);
    const providers = priorityOrder.map((id) => {
      const meta = PROVIDER_METADATA[id];
      const adapter = adapters[id];
      return {
        id,
        name: meta.name,
        developer: meta.developer,
        officialUrl: meta.officialUrl,
        configured: Boolean(adapter?.configured),
        enabled: health[id]?.enabled !== false,
        defaultModel: adapter?.defaultModel || meta.defaultModel,
        recommendedModels: meta.recommendedModels,
        authMethod: meta.authMethod,
        health: health[id],
        ...(id === 'meta_ai' ? { museModels: META_MUSE_MODELS } : {}),
      };
    });
    return {
      priorityOrder,
      fallbackEnabled,
      timeoutMs,
      maxRetries,
      configuredCount: providers.filter((p) => p.configured).length,
      totalProviders: providers.length,
      providers,
      health,
    };
  }

  return {
    isConfigured,
    getConfiguredMap,
    getCatalogAndHealth,
    generateReply,
    generateStream,
    healthTracker,
  };
}
