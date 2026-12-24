const COUNCIL_PLATFORMS = Object.freeze({
  grok: {
    id: 'grok',
    name: 'Grok',
    developer: 'xAI',
    officialUrl: 'https://grok.com/',
    strengths: 'Real-time X data, live web search, Grok Bot agents',
  },
  claude: {
    id: 'claude',
    name: 'Claude',
    developer: 'Anthropic',
    officialUrl: 'https://claude.ai/',
    strengths: 'Coding, long-document analysis, organized Projects',
  },
  chatgpt: {
    id: 'chatgpt',
    name: 'ChatGPT',
    developer: 'OpenAI',
    officialUrl: 'https://chatgpt.com/',
    strengths: 'General-purpose tasks, creative writing, image tools',
  },
  meta_ai: {
    id: 'meta_ai',
    name: 'Meta AI',
    developer: 'Meta',
    officialUrl: 'https://www.meta.ai/',
    strengths: 'Free multimodal chat, image/video generation',
  },
  gemini: {
    id: 'gemini',
    name: 'Gemini',
    developer: 'Google',
    officialUrl: 'https://gemini.google.com/',
    strengths: 'Google Workspace integration, Deep Research, media generation',
  },
});

export function getAiCouncilStatus(aiConfig) {
  return {
    grok: Boolean(aiConfig.grokApiKey),
    claude: Boolean(aiConfig.claudeApiKey),
    chatgpt: Boolean(aiConfig.openaiApiKey),
    meta_ai: Boolean(aiConfig.metaApiKey),
    gemini: Boolean(aiConfig.geminiApiKey),
  };
}

export function validateAiCouncilRequest(body) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) {
    return { error: 'Request body must be a JSON object.' };
  }
  const prompt = String(body.prompt || '').trim();
  if (!prompt) {
    return { error: 'prompt is required.' };
  }
  if (prompt.length > 8000) {
    return { error: 'prompt must be 8000 characters or fewer.' };
  }
  const systemPrompt = String(
    body.systemPrompt || 'You are a helpful AI council member providing a clear, concise answer.'
  )
    .trim()
    .slice(0, 1500);

  let platforms = Object.keys(COUNCIL_PLATFORMS);
  if (Array.isArray(body.platforms) && body.platforms.length > 0) {
    platforms = Array.from(
      new Set(
        body.platforms
          .map((p) => String(p || '').trim().toLowerCase())
          .filter((p) => Object.prototype.hasOwnProperty.call(COUNCIL_PLATFORMS, p))
      )
    );
    if (platforms.length === 0) {
      return {
        error: `platforms must contain one or more of: ${Object.keys(COUNCIL_PLATFORMS).join(', ')}`,
      };
    }
  }

  const maxTokensRaw = Number(body.maxTokens ?? 600);
  const maxTokens = Number.isInteger(maxTokensRaw)
    ? Math.min(Math.max(maxTokensRaw, 64), 2048)
    : 600;

  return {
    value: { prompt, systemPrompt, platforms, maxTokens },
  };
}

async function fetchJsonWithTimeout(fetchImpl, url, options, timeoutMs) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetchImpl(url, { ...options, signal: controller.signal });
    const text = await response.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch {
      data = null;
    }
    if (!response.ok) {
      const msg =
        data?.error?.message ||
        data?.message ||
        `Provider returned HTTP ${response.status}.`;
      throw new Error(msg);
    }
    return data;
  } finally {
    clearTimeout(timer);
  }
}

async function queryOpenAiCompatible({
  fetchImpl,
  baseUrl,
  apiKey,
  model,
  prompt,
  systemPrompt,
  maxTokens,
  timeoutMs,
}) {
  const data = await fetchJsonWithTimeout(
    fetchImpl,
    `${baseUrl}/v1/chat/completions`,
    {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${apiKey}`,
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({
        model,
        max_tokens: maxTokens,
        messages: [
          { role: 'system', content: systemPrompt },
          { role: 'user', content: prompt },
        ],
      }),
    },
    timeoutMs
  );
  const reply = String(data?.choices?.[0]?.message?.content || '').trim();
  if (!reply) throw new Error('Provider returned an empty response.');
  return { reply, model: String(data?.model || model) };
}

async function queryClaude({ fetchImpl, aiConfig, prompt, systemPrompt, maxTokens, timeoutMs }) {
  const data = await fetchJsonWithTimeout(
    fetchImpl,
    `${aiConfig.claudeBaseUrl}/v1/messages`,
    {
      method: 'POST',
      headers: {
        'x-api-key': aiConfig.claudeApiKey,
        'anthropic-version': '2023-06-01',
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({
        model: aiConfig.claudeModel,
        max_tokens: maxTokens,
        system: systemPrompt,
        messages: [{ role: 'user', content: prompt }],
      }),
    },
    timeoutMs
  );
  const parts = Array.isArray(data?.content) ? data.content : [];
  const reply = parts
    .filter((p) => p && p.type === 'text' && typeof p.text === 'string')
    .map((p) => p.text)
    .join('\n')
    .trim();
  if (!reply) throw new Error('Anthropic returned an empty response.');
  return { reply, model: String(data?.model || aiConfig.claudeModel) };
}

async function queryGemini({ fetchImpl, aiConfig, prompt, systemPrompt, maxTokens, timeoutMs }) {
  const endpoint = `${aiConfig.geminiBaseUrl}/v1beta/models/${encodeURIComponent(
    aiConfig.geminiModel
  )}:generateContent`;
  const data = await fetchJsonWithTimeout(
    fetchImpl,
    endpoint,
    {
      method: 'POST',
      headers: {
        'x-goog-api-key': aiConfig.geminiApiKey,
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: systemPrompt }] },
        contents: [{ role: 'user', parts: [{ text: prompt }] }],
        generationConfig: { maxOutputTokens: maxTokens },
      }),
    },
    timeoutMs
  );
  const parts = data?.candidates?.[0]?.content?.parts;
  const reply = Array.isArray(parts)
    ? parts
        .filter((p) => typeof p?.text === 'string')
        .map((p) => p.text)
        .join('\n')
        .trim()
    : '';
  if (!reply) throw new Error('Gemini returned an empty response.');
  return { reply, model: aiConfig.geminiModel };
}

export function createAiCouncilService({ aiConfig, fetchImpl = globalThis.fetch, timeoutMs = 15_000 }) {
  async function invokeOne(platformId, req) {
    const meta = COUNCIL_PLATFORMS[platformId];
    const startMs = Date.now();
    try {
      let result = null;
      if (platformId === 'grok') {
        if (!aiConfig.grokApiKey) return unconfigured(meta);
        result = await queryOpenAiCompatible({
          fetchImpl,
          baseUrl: aiConfig.grokBaseUrl,
          apiKey: aiConfig.grokApiKey,
          model: aiConfig.grokModel,
          ...req,
          timeoutMs,
        });
      } else if (platformId === 'claude') {
        if (!aiConfig.claudeApiKey) return unconfigured(meta);
        result = await queryClaude({ fetchImpl, aiConfig, ...req, timeoutMs });
      } else if (platformId === 'chatgpt') {
        if (!aiConfig.openaiApiKey) return unconfigured(meta);
        result = await queryOpenAiCompatible({
          fetchImpl,
          baseUrl: aiConfig.openaiBaseUrl,
          apiKey: aiConfig.openaiApiKey,
          model: aiConfig.openaiModel,
          ...req,
          timeoutMs,
        });
      } else if (platformId === 'meta_ai') {
        if (!aiConfig.metaApiKey) return unconfigured(meta);
        result = await queryOpenAiCompatible({
          fetchImpl,
          baseUrl: aiConfig.metaBaseUrl,
          apiKey: aiConfig.metaApiKey,
          model: aiConfig.metaModel,
          ...req,
          timeoutMs,
        });
      } else if (platformId === 'gemini') {
        if (!aiConfig.geminiApiKey) return unconfigured(meta);
        result = await queryGemini({ fetchImpl, aiConfig, ...req, timeoutMs });
      }
      return {
        platform: meta.id,
        name: meta.name,
        developer: meta.developer,
        officialUrl: meta.officialUrl,
        strengths: meta.strengths,
        status: 'ok',
        model: result.model,
        latencyMs: Date.now() - startMs,
        reply: result.reply,
      };
    } catch (err) {
      return {
        platform: meta.id,
        name: meta.name,
        developer: meta.developer,
        officialUrl: meta.officialUrl,
        strengths: meta.strengths,
        status: 'error',
        latencyMs: Date.now() - startMs,
        error: err?.message || 'Upstream AI request failed.',
      };
    }
  }

  function unconfigured(meta) {
    return {
      platform: meta.id,
      name: meta.name,
      developer: meta.developer,
      officialUrl: meta.officialUrl,
      strengths: meta.strengths,
      status: 'not_configured',
      error: `${meta.name} API key is not configured on the server; use ${meta.officialUrl} handoff in the app.`,
    };
  }

  async function runCouncil(req) {
    const responses = await Promise.all(req.platforms.map((p) => invokeOne(p, req)));
    return {
      prompt: req.prompt,
      completedCount: responses.filter((r) => r.status === 'ok').length,
      totalRequested: responses.length,
      responses,
    };
  }

  return {
    getStatus: () => getAiCouncilStatus(aiConfig),
    runCouncil,
  };
}
