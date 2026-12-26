import { redactSecrets } from './crypto.mjs';

const COUNCIL_PLATFORMS = Object.freeze({
  grok: {
    id: 'grok',
    name: 'Grok',
    developer: 'xAI',
    officialUrl: 'https://grok.com/',
    strengths: 'Real-time X data, live web search, Grok Bot agents',
    researchFocus:
      'Focus on current real-world context, recent developments, live trends, and fact-checking time-sensitive claims. State uncertainty clearly if live web results are unavailable.',
  },
  claude: {
    id: 'claude',
    name: 'Claude',
    developer: 'Anthropic',
    officialUrl: 'https://claude.ai/',
    strengths: 'Coding, long-document analysis, organized Projects',
    researchFocus:
      'Focus on careful structured analysis, edge cases, trade-offs, technical accuracy, and clear verification of reasoning.',
  },
  chatgpt: {
    id: 'chatgpt',
    name: 'ChatGPT',
    developer: 'OpenAI',
    officialUrl: 'https://chatgpt.com/',
    strengths: 'General-purpose tasks, creative writing, image tools',
    researchFocus:
      'Focus on a well-rounded answer covering practical step-by-step recommendations, clear examples, and helpful creative alternatives.',
  },
  meta_ai: {
    id: 'meta_ai',
    name: 'Meta AI',
    developer: 'Meta',
    officialUrl: 'https://www.meta.ai/',
    strengths: 'Free multimodal chat, image/video generation',
    researchFocus:
      'Focus on a crisp, conversational, easy-to-scan explanation with concrete takeaways and visual/multimodal ideas when useful.',
  },
  gemini: {
    id: 'gemini',
    name: 'Gemini',
    developer: 'Google',
    officialUrl: 'https://gemini.google.com/',
    strengths: 'Google Workspace integration, Deep Research, media generation',
    researchFocus:
      'Focus on comprehensive structured research, key facts, risks/caveats, and an actionable checklist.',
  },
});

const SYNTHESIS_PRIORITY = Object.freeze(['gemini', 'claude', 'chatgpt', 'grok', 'meta_ai']);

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
  const systemPrompt = String(body.systemPrompt || '').trim().slice(0, 1500);
  const synthesize = body.synthesize !== false;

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

  const maxTokensRaw = Number(body.maxTokens ?? 650);
  const maxTokens = Number.isInteger(maxTokensRaw)
    ? Math.min(Math.max(maxTokensRaw, 64), 2048)
    : 650;

  return {
    value: { prompt, systemPrompt, platforms, maxTokens, synthesize },
  };
}

function buildRoleSystemPrompt(meta, userSystemPrompt) {
  const base = userSystemPrompt
    ? `${userSystemPrompt}\n`
    : `You are ${meta.name} (${meta.developer}) participating in a multi-AI research council.\n`;
  return (
    `${base}Research the user's question carefully and give a clear, honest, concise answer. ` +
    `${meta.researchFocus} Avoid fabricating facts, prices, or citations.`
  );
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
  } catch (err) {
    if (err?.name === 'AbortError') {
      const timeoutErr = new Error('Upstream AI provider request timed out.');
      timeoutErr.statusCode = 504;
      throw timeoutErr;
    }
    throw err;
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
  const isGemini25 = aiConfig.geminiModel.toLowerCase().startsWith('gemini-2.5');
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
        generationConfig: {
          maxOutputTokens: maxTokens,
          ...(isGemini25 ? { thinkingConfig: { thinkingBudget: 0 } } : {}),
        },
      }),
    },
    timeoutMs
  );
  const parts = data?.candidates?.[0]?.content?.parts;
  const reply = Array.isArray(parts)
    ? parts
        .filter((p) => p && !p.thought && typeof p.text === 'string')
        .map((p) => p.text)
        .join('\n')
        .trim()
    : '';
  if (!reply) throw new Error('Gemini returned an empty response.');
  return { reply, model: aiConfig.geminiModel };
}

export function createAiCouncilService({ aiConfig, fetchImpl = globalThis.fetch, timeoutMs = 15_000 }) {
  function isPlatformConfigured(platformId) {
    if (platformId === 'grok') return Boolean(aiConfig.grokApiKey);
    if (platformId === 'claude') return Boolean(aiConfig.claudeApiKey);
    if (platformId === 'chatgpt') return Boolean(aiConfig.openaiApiKey);
    if (platformId === 'meta_ai') return Boolean(aiConfig.metaApiKey);
    if (platformId === 'gemini') return Boolean(aiConfig.geminiApiKey);
    return false;
  }

  async function callProvider(platformId, { prompt, systemPrompt, maxTokens }) {
    if (platformId === 'grok') {
      return queryOpenAiCompatible({
        fetchImpl,
        baseUrl: aiConfig.grokBaseUrl,
        apiKey: aiConfig.grokApiKey,
        model: aiConfig.grokModel,
        prompt,
        systemPrompt,
        maxTokens,
        timeoutMs,
      });
    }
    if (platformId === 'claude') {
      return queryClaude({ fetchImpl, aiConfig, prompt, systemPrompt, maxTokens, timeoutMs });
    }
    if (platformId === 'chatgpt') {
      return queryOpenAiCompatible({
        fetchImpl,
        baseUrl: aiConfig.openaiBaseUrl,
        apiKey: aiConfig.openaiApiKey,
        model: aiConfig.openaiModel,
        prompt,
        systemPrompt,
        maxTokens,
        timeoutMs,
      });
    }
    if (platformId === 'meta_ai') {
      return queryOpenAiCompatible({
        fetchImpl,
        baseUrl: aiConfig.metaBaseUrl,
        apiKey: aiConfig.metaApiKey,
        model: aiConfig.metaModel,
        prompt,
        systemPrompt,
        maxTokens,
        timeoutMs,
      });
    }
    return queryGemini({ fetchImpl, aiConfig, prompt, systemPrompt, maxTokens, timeoutMs });
  }

  async function invokeOne(platformId, req) {
    const meta = COUNCIL_PLATFORMS[platformId];
    if (!isPlatformConfigured(platformId)) return unconfigured(meta);
    const startMs = Date.now();
    try {
      const result = await callProvider(platformId, {
        prompt: req.prompt,
        systemPrompt: buildRoleSystemPrompt(meta, req.systemPrompt),
        maxTokens: req.maxTokens,
      });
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
        error: redactSecrets(err?.message || 'Upstream AI request failed.'),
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

  async function synthesizeConsensus(prompt, okResponses) {
    if (okResponses.length === 0) return null;
    const synthPlatform = SYNTHESIS_PRIORITY.find((p) => isPlatformConfigured(p));
    if (!synthPlatform) return null;
    const synthMeta = COUNCIL_PLATFORMS[synthPlatform];

    const compiled = okResponses
      .map((r) => `### ${r.name} (${r.developer})\n${r.reply.slice(0, 2000)}`)
      .join('\n\n');

    const synthesisPrompt =
      `User question:\n${prompt}\n\n` +
      `Research answers received from ${okResponses.length} AI platform(s):\n\n${compiled}\n\n` +
      `Write one crisp, unified answer that highlights consensus facts, notes any meaningful differences between models, and gives the best clear takeaway. Only reference answers shown above.`;

    try {
      const result = await callProvider(synthPlatform, {
        prompt: synthesisPrompt,
        systemPrompt:
          'You synthesize multiple AI research answers into one balanced, concise, well-verified final answer. Never invent answers from platforms not listed.',
        maxTokens: 700,
      });
      return {
        status: 'ok',
        provider: synthMeta.id,
        providerName: synthMeta.name,
        model: result.model,
        summary: result.reply,
        sourcesCount: okResponses.length,
      };
    } catch (err) {
      return {
        status: 'error',
        provider: synthMeta.id,
        providerName: synthMeta.name,
        error: redactSecrets(err?.message || 'Could not synthesize consensus summary.'),
        sourcesCount: okResponses.length,
      };
    }
  }

  async function runCouncil(req) {
    const responses = await Promise.all(req.platforms.map((p) => invokeOne(p, req)));
    const okResponses = responses.filter((r) => r.status === 'ok');
    const synthesis =
      req.synthesize !== false && okResponses.length > 0
        ? await synthesizeConsensus(req.prompt, okResponses)
        : null;

    return {
      prompt: req.prompt,
      completedCount: okResponses.length,
      totalRequested: responses.length,
      responses,
      ...(synthesis ? { synthesis } : {}),
    };
  }

  return {
    getStatus: () => getAiCouncilStatus(aiConfig),
    runCouncil,
  };
}
