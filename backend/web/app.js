/* Neon AI — Cross-Device Responsive Web Client
 * Works on MacBook (Safari/Chrome/Edge/Firefox), Windows, Chromebook, Linux,
 * iPad, iPhone, and Android browsers using the existing Neon-AI Node.js API.
 *
 * Security invariants:
 * - Zero innerHTML / outerHTML / eval / document.write (strict DOM node creation).
 * - Session/ID bearer tokens live strictly in JS memory (never localStorage/sessionStorage).
 * - External URLs validated to https:/http: only before rendering anchor links.
 */

const MODULES = [
  { id: 'chat', label: 'Studio', shortLabel: 'Studio', icon: '✦', key: '1', subtitle: 'Smart AI Studio • Streaming chat & attachments' },
  { id: 'research', label: 'Research 2.0', shortLabel: 'Research', icon: '◎', key: '2', subtitle: 'Verified multi-source research & citations' },
  { id: 'council', label: 'AI Council', shortLabel: 'Council', icon: '⬡', key: '3', subtitle: 'Multi-provider responses & official web handoffs' },
  { id: 'flights', label: 'Flights', shortLabel: 'Flights', icon: '✈', key: '4', subtitle: 'Live Duffel flight search & fare comparison' },
  { id: 'football', label: 'Football', shortLabel: 'Football', icon: '⚽', key: '5', subtitle: 'Football Kingdom standings & match results' },
  { id: 'wallet', label: 'Neon Pay', shortLabel: 'Wallet', icon: '◈', key: '6', subtitle: 'Internal sandbox double-entry wallet & checkout' },
  { id: 'lab', label: 'Prompt Lab', shortLabel: 'Lab', icon: '⌘', key: '7', subtitle: 'Structured blueprints & architecture prompts' },
  { id: 'engine', label: 'Engine', shortLabel: 'Engine', icon: '◉', key: '8', subtitle: 'Backend health, AI providers & quota status' },
];

const MOBILE_PRIMARY_IDS = ['chat', 'research', 'council', 'wallet', 'engine'];

const STARTER_PROMPTS = [
  'Compare SwiftUI vs Jetpack Compose for a cross-device app',
  'Plan a productive 48-hour weekend itinerary in Tokyo',
  'Explain double-entry accounting in plain English',
  'Draft a concise launch checklist for a responsive PWA',
];

const WEB_HANDOFFS = [
  { name: 'Gemini', url: 'https://gemini.google.com/' },
  { name: 'ChatGPT', url: 'https://chatgpt.com/' },
  { name: 'Claude', url: 'https://claude.ai/' },
  { name: 'Grok', url: 'https://grok.com/' },
  { name: 'Meta AI', url: 'https://www.meta.ai/' },
];

const isApplePlatform =
  typeof navigator !== 'undefined' &&
  /Mac|iPhone|iPad|iPod/i.test(navigator.platform || navigator.userAgent || '');

const state = {
  activeModule: 'chat',
  // Auth bearer token stays strictly in JS memory only.
  authToken: '',
  accountId: '',
  backendBaseUrl: '',
  themePref: readSafeThemePref(),
  status: null,
  quota: null,
  providers: [],
  messages: [],
  chatBusy: false,
  chatProvider: 'auto',
  pendingAttachment: null,
  researchBusy: false,
  researchResult: null,
  researchMode: 'standard',
  councilBusy: false,
  councilResult: null,
  flightOffers: [],
  flightBusy: false,
  footballCompetitions: [],
  footballCode: 'PL',
  footballFilter: 'ALL',
  footballStandings: [],
  footballMatches: [],
  footballSource: '',
  footballEventsByMatch: {},
  footballEventsLoading: '',
  footballBusy: false,
  wallet: null,
  walletLedger: [],
  merchants: [],
  walletBusy: false,
  pendingPaymentKey: '',
  lastPaymentReceipt: null,
  labOutput: '',
  labBusy: false,
  installPromptEvent: null,
};

function readSafeThemePref() {
  try {
    const raw = window.localStorage.getItem('neon_theme_pref');
    if (raw === 'dark' || raw === 'light' || raw === 'auto') return raw;
  } catch {
    // Storage unavailable (private browsing restrictions).
  }
  return 'auto';
}

function saveSafeThemePref(pref) {
  try {
    window.localStorage.setItem('neon_theme_pref', pref);
  } catch {
    // Ignore storage errors gracefully.
  }
}

function resolveTheme(pref) {
  if (pref === 'dark' || pref === 'light') return pref;
  if (window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches) {
    return 'light';
  }
  return 'dark';
}

function applyTheme() {
  const effective = resolveTheme(state.themePref);
  document.documentElement.setAttribute('data-theme', effective);
  const label = document.getElementById('theme-label');
  if (label) {
    label.textContent = `Theme: ${state.themePref.charAt(0).toUpperCase()}${state.themePref.slice(1)}`;
  }
}

function cycleTheme() {
  const order = ['auto', 'dark', 'light'];
  const idx = order.indexOf(state.themePref);
  state.themePref = order[(idx + 1) % order.length];
  saveSafeThemePref(state.themePref);
  applyTheme();
  showToast(`Theme set to ${state.themePref}`);
}

// Strict safe DOM helper (never uses innerHTML).
function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, val] of Object.entries(attrs)) {
    if (val === null || val === undefined || val === false) continue;
    if (key === 'className') {
      node.className = String(val);
    } else if (key === 'textContent') {
      node.textContent = String(val);
    } else if (key.startsWith('on') && typeof val === 'function') {
      node.addEventListener(key.slice(2).toLowerCase(), val);
    } else if (key === 'dataset' && typeof val === 'object') {
      for (const [dk, dv] of Object.entries(val)) {
        node.dataset[dk] = String(dv);
      }
    } else if (val === true) {
      node.setAttribute(key, '');
    } else {
      node.setAttribute(key, String(val));
    }
  }
  const list = Array.isArray(children) ? children : [children];
  for (const child of list) {
    if (child === null || child === undefined || child === false) continue;
    node.appendChild(typeof child === 'string' || typeof child === 'number' ? document.createTextNode(String(child)) : child);
  }
  return node;
}

function clearNode(node) {
  while (node.firstChild) node.removeChild(node.firstChild);
}

function safeExternalUrl(raw) {
  try {
    const parsed = new URL(String(raw || ''), window.location.origin);
    if (parsed.protocol === 'https:' || parsed.protocol === 'http:') return parsed.href;
  } catch {
    // Reject invalid URLs.
  }
  return '';
}

function formatCents(cents, currency = 'USD') {
  const numeric = Number(cents || 0);
  const abs = Math.abs(Math.trunc(numeric));
  const major = Math.floor(abs / 100);
  const minor = String(abs % 100).padStart(2, '0');
  const sign = numeric < 0 ? '-' : '';
  const sym = currency === 'EUR' ? '€' : currency === 'GBP' ? '£' : '$';
  return `${sign}${sym}${major.toLocaleString()}.${minor}`;
}

function parseDollarsToCents(input) {
  const clean = String(input || '').trim().replace(/^\$/, '');
  if (!/^\d{1,7}(?:\.\d{1,2})?$/.test(clean)) return null;
  const [dollars, frac = ''] = clean.split('.');
  const cents = Number(dollars) * 100 + Number(frac.padEnd(2, '0'));
  return Number.isSafeInteger(cents) && cents > 0 ? cents : null;
}

function randomId(prefix = 'req') {
  if (window.crypto && typeof window.crypto.randomUUID === 'function') {
    return `${prefix}_${window.crypto.randomUUID().replace(/-/g, '')}`;
  }
  return `${prefix}_${Date.now()}_${Math.random().toString(16).slice(2, 10)}`;
}

function showToast(message, tone = '') {
  const region = document.getElementById('toast-region');
  if (!region) return;
  const toast = el('div', { className: `toast ${tone}`.trim(), textContent: message });
  region.appendChild(toast);
  window.setTimeout(() => {
    if (toast.parentNode === region) region.removeChild(toast);
  }, 3600);
}

function apiUrl(pathname) {
  const base = state.backendBaseUrl ? state.backendBaseUrl.replace(/\/+$/, '') : '';
  return `${base}${pathname}`;
}

function authHeaders(extra = {}) {
  const headers = { ...extra };
  if (state.authToken) {
    headers.Authorization = `Bearer ${state.authToken}`;
  }
  return headers;
}

async function apiFetchJson(pathname, options = {}) {
  const res = await fetch(apiUrl(pathname), {
    ...options,
    headers: authHeaders({
      ...(options.body ? { 'Content-Type': 'application/json' } : {}),
      ...(options.headers || {}),
    }),
  });
  let data = null;
  try {
    data = await res.json();
  } catch {
    data = null;
  }
  if (res.status === 401 && state.authToken) {
    state.authToken = '';
    state.accountId = '';
    updateAuthIndicators();
    showToast('Session expired — please sign in again.', 'err');
  }
  if (!res.ok) {
    const err = new Error(data?.error || data?.message || `Request failed (${res.status})`);
    err.status = res.status;
    err.data = data;
    throw err;
  }
  return data;
}

function detectDeviceLabel() {
  const ua = navigator.userAgent || '';
  if (/iPad/i.test(ua) || (/Macintosh/i.test(ua) && navigator.maxTouchPoints > 1)) return 'iPadOS Web';
  if (/iPhone/i.test(ua)) return 'iOS Web';
  if (/Macintosh/i.test(ua)) return 'macOS Web';
  if (/CrOS/i.test(ua)) return 'ChromeOS Web';
  if (/Windows/i.test(ua)) return 'Windows Web';
  if (/Android/i.test(ua)) return 'Android Web';
  if (/Linux/i.test(ua)) return 'Linux Web';
  return 'Web App';
}

function updateAuthIndicators() {
  const signedIn = Boolean(state.authToken);
  const topBtn = document.getElementById('topbar-account-btn');
  const sideLabel = document.getElementById('account-label');
  if (topBtn) {
    topBtn.textContent = signedIn ? (state.accountId ? state.accountId.slice(0, 12) : 'Connected') : 'Sign in';
  }
  if (sideLabel) {
    sideLabel.textContent = signedIn ? 'Signed In' : 'Account';
  }
}

function updateStatusSidebar() {
  const pill = document.getElementById('sidebar-status-pill');
  const detail = document.getElementById('sidebar-quota-detail');
  if (!pill || !detail) return;
  if (!navigator.onLine) {
    pill.textContent = 'Offline';
    pill.className = 'status-pill warn';
    detail.textContent = 'Waiting for network';
    return;
  }
  if (!state.status) {
    pill.textContent = 'Connecting';
    pill.className = 'status-pill';
    detail.textContent = 'Checking Neon AI API…';
    return;
  }
  pill.textContent = state.status.ok ? 'Online' : 'Degraded';
  pill.className = `status-pill ${state.status.ok ? 'ok' : 'err'}`;
  if (state.quota) {
    const used = Number(state.quota.usedToday ?? state.quota.used ?? 0);
    const limit = Number(state.quota.dailyLimit ?? state.status.freePlan?.dailyLimit ?? 20);
    detail.textContent = `${Math.max(0, limit - used)}/${limit} tasks left today`;
  } else if (state.authToken) {
    detail.textContent = `Signed in • ${state.providers.length} AI providers`;
  } else {
    detail.textContent = `${state.providers.length || 0} providers • Sign in to sync`;
  }
}

function renderNavigation() {
  const sidebarNav = document.getElementById('sidebar-nav');
  const bottomNav = document.getElementById('bottom-nav');
  if (sidebarNav) {
    clearNode(sidebarNav);
    for (const mod of MODULES) {
      const btn = el(
        'button',
        {
          type: 'button',
          className: 'nav-item',
          'aria-current': state.activeModule === mod.id ? 'page' : false,
          onClick: () => selectModule(mod.id),
        },
        [
          el('span', { className: 'nav-icon', 'aria-hidden': 'true', textContent: mod.icon }),
          el('span', { className: 'nav-label', textContent: mod.label }),
          el('span', { className: 'nav-key', 'aria-hidden': 'true', textContent: `${isApplePlatform ? '⌘' : 'Alt+'}${mod.key}` }),
        ]
      );
      sidebarNav.appendChild(btn);
    }
  }

  if (bottomNav) {
    clearNode(bottomNav);
    for (const id of MOBILE_PRIMARY_IDS) {
      const mod = MODULES.find((m) => m.id === id);
      if (!mod) continue;
      bottomNav.appendChild(
        el(
          'button',
          {
            type: 'button',
            className: 'bottom-nav-btn',
            'aria-current': state.activeModule === mod.id ? 'page' : false,
            onClick: () => selectModule(mod.id),
          },
          [
            el('span', { className: 'bottom-nav-icon', 'aria-hidden': 'true', textContent: mod.icon }),
            el('span', { textContent: mod.shortLabel }),
          ]
        )
      );
    }
  }
}

function selectModule(id) {
  const mod = MODULES.find((m) => m.id === id);
  if (!mod) return;
  state.activeModule = mod.id;
  if (window.location.hash !== `#${mod.id}`) {
    window.history.replaceState(null, '', `#${mod.id}`);
  }
  const titleEl = document.getElementById('view-title');
  const subtitleEl = document.getElementById('view-subtitle');
  if (titleEl) titleEl.textContent = mod.label;
  if (subtitleEl) subtitleEl.textContent = mod.subtitle;

  for (const m of MODULES) {
    const panel = document.getElementById(`view-${m.id}`);
    if (panel) {
      const active = m.id === mod.id;
      panel.hidden = !active;
      panel.classList.toggle('active', active);
    }
  }
  renderNavigation();
  renderActiveView();
}

function renderActiveView() {
  switch (state.activeModule) {
    case 'chat': renderChatView(); break;
    case 'research': renderResearchView(); break;
    case 'council': renderCouncilView(); break;
    case 'flights': renderFlightsView(); break;
    case 'football': renderFootballView(); break;
    case 'wallet': renderWalletView(); break;
    case 'lab': renderLabView(); break;
    case 'engine': renderEngineView(); break;
    default: renderChatView();
  }
}

async function refreshBackendStatus() {
  try {
    const data = await apiFetchJson('/v1/status');
    state.status = data;
    const catalog = data?.aiProviders?.providers || [];
    state.providers = Array.isArray(catalog) ? catalog : [];
    if (state.authToken) {
      await Promise.allSettled([refreshQuota(), refreshWalletData()]);
    }
    updateStatusSidebar();
    if (state.activeModule === 'engine' || state.activeModule === 'chat') {
      renderActiveView();
    }
  } catch {
    state.status = null;
    updateStatusSidebar();
  }
}

async function refreshQuota() {
  if (!state.authToken) return;
  try {
    state.quota = await apiFetchJson('/v1/quota');
    updateStatusSidebar();
  } catch {
    // Non-fatal
  }
}

/* ---------- Module 1: Chat Studio ---------- */
function renderChatView() {
  const container = document.getElementById('view-chat');
  if (!container) return;
  clearNode(container);

  const layout = el('div', { className: 'chat-layout' });

  const providerSelect = el(
    'select',
    {
      className: 'field-select',
      'aria-label': 'AI provider routing',
      style: undefined,
      onChange: (e) => {
        state.chatProvider = e.target.value;
      },
    },
    [
      el('option', { value: 'auto', textContent: 'Auto Failover (Recommended)' }),
      ...state.providers.map((p) =>
        el('option', {
          value: p.id,
          textContent: `${p.label || p.id}${p.configured ? '' : ' (Unconfigured)'}`,
        })
      ),
    ]
  );
  providerSelect.value = state.chatProvider;

  const toolbar = el('div', { className: 'chat-toolbar' }, [
    el('div', { className: 'composer-left' }, [providerSelect]),
    el('button', {
      type: 'button',
      className: 'btn-secondary',
      textContent: 'New Chat',
      disabled: state.messages.length === 0 || state.chatBusy,
      onClick: () => {
        state.messages = [];
        renderChatView();
      },
    }),
  ]);
  layout.appendChild(toolbar);

  const msgList = el('div', { className: 'chat-messages', role: 'log', 'aria-live': 'polite' });
  if (state.messages.length === 0) {
    msgList.appendChild(
      el('div', { className: 'hero-empty' }, [
        el('img', { src: '/icons/neon-icon.svg', alt: '', width: 52, height: 52, className: 'brand-logo' }),
        el('h2', { textContent: 'Ask Neon AI anything' }),
        el('p', { textContent: 'Same Neon AI experience across MacBook, Windows, Chromebook, iPad, iPhone, and Android. Use Enter to send or Shift+Enter for a newline.' }),
        el(
          'div',
          { className: 'starter-grid' },
          STARTER_PROMPTS.map((prompt) =>
            el('button', {
              type: 'button',
              className: 'starter-chip',
              textContent: prompt,
              onClick: () => submitChatPrompt(prompt),
            })
          )
        ),
      ])
    );
  } else {
    for (const m of state.messages) {
      const bubble = el('article', { className: `msg-bubble ${m.role}${m.isError ? ' error' : ''}` }, [
        el('div', { className: 'msg-meta' }, [
          el('span', { textContent: m.role === 'user' ? 'You' : `Neon AI • ${m.provider || 'Router'}` }),
          el('span', { className: 'composer-left' }, [
            m.role === 'assistant' && m.isError && m.retryPrompt
              ? el('button', {
                  type: 'button',
                  className: 'pill-tag amber',
                  textContent: 'Retry',
                  disabled: state.chatBusy,
                  onClick: () => submitChatPrompt(m.retryPrompt),
                })
              : null,
            m.role === 'assistant' && m.text && !m.isError
              ? el('button', {
                  type: 'button',
                  className: 'pill-tag',
                  textContent: 'Copy',
                  onClick: () => copyText(m.text),
                })
              : null,
          ]),
        ]),
        el('p', { className: 'msg-text', textContent: m.text || (m.streaming ? 'Thinking…' : '') }),
        m.previewUrl
          ? el('img', { src: m.previewUrl, alt: 'Attached image', className: 'msg-attachment-img' })
          : null,
      ]);
      msgList.appendChild(bubble);
    }
  }
  layout.appendChild(msgList);

  const fileInput = el('input', {
    type: 'file',
    accept: 'image/png,image/jpeg,image/webp',
    className: 'sr-only',
    id: 'chat-file-input',
    onChange: handleAttachmentSelected,
  });

  const promptInput = el('textarea', {
    id: 'chat-prompt-input',
    className: 'field-textarea',
    placeholder: state.authToken
      ? 'Ask Neon AI anything… (Enter to send, Shift+Enter for newline)'
      : 'Connect your account token in Account to send live backend prompts…',
    rows: 2,
    'aria-label': 'Message prompt',
    disabled: state.chatBusy,
    onKeydown: (e) => {
      if (e.key === 'Enter' && !e.shiftKey) {
        e.preventDefault();
        submitChatPrompt(promptInput.value);
      }
    },
  });

  const composerLeft = el('div', { className: 'composer-left' }, [
    fileInput,
    el('button', {
      type: 'button',
      className: 'btn-secondary',
      textContent: 'Attach Image',
      disabled: state.chatBusy,
      onClick: () => fileInput.click(),
    }),
  ]);
  if (state.pendingAttachment) {
    composerLeft.appendChild(
      el('span', { className: 'attachment-pill' }, [
        el('span', { textContent: state.pendingAttachment.name }),
        el('button', {
          type: 'button',
          className: 'pill-tag',
          'aria-label': 'Remove attachment',
          textContent: '✕',
          onClick: () => {
            if (state.pendingAttachment?.previewUrl) URL.revokeObjectURL(state.pendingAttachment.previewUrl);
            state.pendingAttachment = null;
            renderChatView();
          },
        }),
      ])
    );
  }

  const sendBtn = el('button', {
    type: 'button',
    className: 'btn-primary',
    textContent: state.chatBusy ? 'Sending…' : 'Send',
    disabled: state.chatBusy,
    onClick: () => submitChatPrompt(promptInput.value),
  });

  layout.appendChild(
    el('div', { className: 'composer-card' }, [
      promptInput,
      el('div', { className: 'composer-actions' }, [composerLeft, sendBtn]),
    ])
  );
  container.appendChild(layout);
}

async function handleAttachmentSelected(event) {
  const file = event.target?.files?.[0];
  if (!file) return;
  if (file.size > 3 * 1024 * 1024) {
    showToast('Please pick an image smaller than 3 MB.', 'err');
    return;
  }
  const reader = new FileReader();
  reader.onload = () => {
    const result = String(reader.result || '');
    const comma = result.indexOf(',');
    if (comma < 0) return;
    if (state.pendingAttachment?.previewUrl) URL.revokeObjectURL(state.pendingAttachment.previewUrl);
    state.pendingAttachment = {
      name: file.name,
      mimeType: file.type || 'image/jpeg',
      dataBase64: result.slice(comma + 1),
      previewUrl: URL.createObjectURL(file),
    };
    renderChatView();
  };
  reader.readAsDataURL(file);
}

function processSseFrame(rawFrame, reply) {
  const lines = rawFrame.split('\n');
  let eventName = 'message';
  const dataLines = [];
  for (const line of lines) {
    if (line.startsWith('event:')) eventName = line.slice(6).trim();
    else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim());
  }
  if (!dataLines.length) return false;
  const raw = dataLines.join('\n');
  if (!raw || raw === '[DONE]') return false;
  const evt = JSON.parse(raw);
  let sawQuota = false;
  if (evt.provider) reply.provider = evt.provider;
  if (evt.quota) {
    state.quota = evt.quota;
    sawQuota = true;
    updateStatusSidebar();
  }
  if (eventName === 'error' || evt.error) {
    const err = new Error(evt.error || 'AI stream interrupted.');
    err.interrupted = Boolean(evt.interrupted);
    throw err;
  }
  if (typeof evt.delta === 'string') reply.text += evt.delta;
  else if (eventName === 'done' && typeof evt.text === 'string' && !reply.text) reply.text = evt.text;
  return sawQuota;
}

async function submitChatPrompt(rawText) {
  const prompt = String(rawText || '').trim();
  if (!prompt || state.chatBusy) return;
  const attachment = state.pendingAttachment;
  state.pendingAttachment = null;

  // Build bounded multi-turn history prior to pushing the new user turn
  const history = state.messages
    .filter((m) => !m.isError && !m.streaming && typeof m.text === 'string' && m.text.trim())
    .slice(-16)
    .map((m) => ({
      role: m.role === 'user' ? 'user' : 'model',
      text: m.text.slice(0, 4000),
    }));

  state.messages.push({
    role: 'user',
    text: prompt,
    previewUrl: attachment?.previewUrl || '',
  });
  const reply = { role: 'assistant', text: '', provider: state.chatProvider, streaming: true, retryPrompt: prompt };
  state.messages.push(reply);
  state.chatBusy = true;
  renderChatView();

  try {
    const payload = {
      prompt,
      requestId: randomId('webchat'),
      ...(history.length > 0 ? { history } : {}),
      ...(state.chatProvider !== 'auto' ? { provider: state.chatProvider } : {}),
      ...(attachment ? { attachment: { mimeType: attachment.mimeType, dataBase64: attachment.dataBase64 } } : {}),
    };

    const res = await fetch(apiUrl('/v1/ai/chat/stream'), {
      method: 'POST',
      headers: authHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify(payload),
    });

    if (res.status === 401) {
      throw new Error('Sign in via Account to send authenticated chat requests to the backend.');
    }
    if (!res.ok) {
      let errMsg = `Chat failed (${res.status})`;
      try {
        const j = await res.json();
        errMsg = j?.error || errMsg;
      } catch {
        // Ignore parse error
      }
      throw new Error(errMsg);
    }

    const contentType = res.headers.get('content-type') || '';
    let gotQuotaInStream = false;
    if (contentType.includes('text/event-stream') && res.body) {
      const reader = res.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        const parts = buffer.split('\n\n');
        buffer = parts.pop() || '';
        for (const chunk of parts) {
          try {
            if (processSseFrame(chunk, reply)) gotQuotaInStream = true;
          } catch (inner) {
            if (inner.name !== 'SyntaxError') throw inner;
          }
        }
        updateStreamingMessageUi();
      }
      // Flush any trailing SSE frame without terminating double newline
      if (buffer.trim()) {
        try {
          if (processSseFrame(buffer, reply)) gotQuotaInStream = true;
        } catch (inner) {
          if (inner.name !== 'SyntaxError') throw inner;
        }
      }
    } else {
      const json = await res.json();
      reply.text = json?.text || json?.reply || json?.content || 'No response text returned.';
      reply.provider = json?.provider || reply.provider;
      if (json?.quota) {
        state.quota = json.quota;
        gotQuotaInStream = true;
        updateStatusSidebar();
      }
    }

    reply.streaming = false;
    if (!gotQuotaInStream) await refreshQuota();
  } catch (err) {
    reply.streaming = false;
    reply.isError = true;
    reply.text = err?.message || 'Unable to reach Neon AI backend.';
  } finally {
    state.chatBusy = false;
    renderChatView();
  }
}

function updateStreamingMessageUi() {
  const nodes = document.querySelectorAll('#view-chat .msg-bubble.assistant .msg-text');
  const lastNode = nodes[nodes.length - 1];
  const lastMsg = state.messages[state.messages.length - 1];
  if (lastNode && lastMsg && lastMsg.role === 'assistant') {
    lastNode.textContent = lastMsg.text || 'Thinking…';
  }
}

/* ---------- Module 2: Research 2.0 ---------- */
function renderResearchView() {
  const container = document.getElementById('view-research');
  if (!container) return;
  clearNode(container);

  const qInput = el('input', {
    type: 'search',
    className: 'field-input',
    placeholder: 'Ask a research question to verify across sources…',
    'aria-label': 'Research question',
    onKeydown: (e) => {
      if (e.key === 'Enter') runResearch(qInput.value);
    },
  });

  const modeSelect = el(
    'select',
    {
      className: 'field-select',
      'aria-label': 'Research depth',
      onChange: (e) => { state.researchMode = e.target.value; },
    },
    [
      el('option', { value: 'standard', textContent: 'Standard Verify' }),
      el('option', { value: 'deep', textContent: 'Deep Multi-Source' }),
    ]
  );
  modeSelect.value = state.researchMode;

  container.appendChild(
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title', textContent: 'Intelligence 2.0 Research Studio' }),
      el('p', { className: 'card-subtitle', textContent: 'Evidence-grounded answers with live source citations. Uses your existing backend /v1/research engine.' }),
      el('div', { className: 'form-row' }, [
        el('label', { className: 'field-label' }, ['Research Question', qInput]),
        el('label', { className: 'field-label' }, ['Depth', modeSelect]),
        el('button', {
          type: 'button',
          className: 'btn-primary',
          textContent: state.researchBusy ? 'Researching…' : 'Research',
          disabled: state.researchBusy,
          onClick: () => runResearch(qInput.value),
        }),
      ]),
    ])
  );

  if (state.researchResult) {
    const r = state.researchResult;
    const sources = Array.isArray(r.sources) ? r.sources : Array.isArray(r.citations) ? r.citations : [];
    const citeMeta = r.citations && typeof r.citations === 'object' ? r.citations : null;
    const citeList = el('ul', { className: 'citation-list' });
    for (const s of sources) {
      const safeHref = safeExternalUrl(s.url || s.link);
      citeList.appendChild(
        el('li', { className: 'citation-item' }, [
          safeHref
            ? el('a', { href: safeHref, target: '_blank', rel: 'noopener noreferrer', className: 'citation-link', textContent: s.title || safeHref })
            : el('span', { textContent: s.title || 'Source' }),
          s.snippet ? el('span', { className: 'card-subtitle', textContent: s.snippet }) : null,
        ])
      );
    }

    const summaryCardChildren = [
      el('div', { className: 'msg-meta' }, [
        el('span', { textContent: r.providerName || r.provider || 'RESEARCH ENGINE' }),
        citeMeta
          ? el('span', { className: 'pill-tag mint', textContent: `${citeMeta.referencedCount ?? 0}/${sources.length} cited` })
          : null,
      ]),
      el('h3', { className: 'card-title', textContent: 'Verified Summary' }),
      el('p', { className: 'msg-text', textContent: r.answer || r.summary || 'No summary returned.' }),
    ];
    if (r.latencyMs) {
      summaryCardChildren.push(
        el('p', { className: 'card-subtitle mono', textContent: `${r.latencyMs}ms • ${r.zeroCostNotice || 'Grounded in retrieved sources'}` })
      );
    }

    container.appendChild(
      el('div', { className: 'grid-2' }, [
        el('div', { className: 'card' }, summaryCardChildren),
        el('div', { className: 'card' }, [
          el('h3', { className: 'card-title', textContent: `Sources (${sources.length})` }),
          sources.length ? citeList : el('p', { className: 'card-subtitle', textContent: 'No external sources returned.' }),
        ]),
      ])
    );

    if (r.consensus && r.consensus.summary) {
      container.appendChild(
        el('div', { className: 'card' }, [
          el('div', { className: 'msg-meta' }, [
            el('span', { textContent: `CONSENSUS CHECK • ${r.consensus.comparedProvider || 'Secondary model'}` }),
            el('span', { className: 'pill-tag blue', textContent: 'Cross-Model' }),
          ]),
          el('p', { className: 'msg-text', textContent: r.consensus.summary }),
          r.consensus.disclaimer
            ? el('p', { className: 'card-subtitle', textContent: r.consensus.disclaimer })
            : null,
        ])
      );
    }
  }
}

async function runResearch(rawQuery) {
  const question = String(rawQuery || '').trim();
  if (!question || state.researchBusy) return;
  state.researchBusy = true;
  renderResearchView();
  try {
    state.researchResult = await apiFetchJson('/v1/research', {
      method: 'POST',
      body: JSON.stringify({ question, mode: state.researchMode, requestId: randomId('webresearch') }),
    });
    await refreshQuota();
  } catch (err) {
    state.researchResult = { answer: err.message, sources: [] };
  } finally {
    state.researchBusy = false;
    renderResearchView();
  }
}

/* ---------- Module 3: AI Council ---------- */
function renderCouncilView() {
  const container = document.getElementById('view-council');
  if (!container) return;
  clearNode(container);

  const promptInput = el('textarea', {
    className: 'field-textarea',
    placeholder: 'Ask multiple configured AI providers at once…',
    'aria-label': 'AI Council prompt',
  });

  container.appendChild(
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title', textContent: 'AI Council & Official Web Handoffs' }),
      el('p', { className: 'card-subtitle', textContent: 'Query backend-configured providers in parallel, or jump directly to official web platforms in a new tab.' }),
      promptInput,
      el('div', { className: 'composer-actions', style: undefined }, [
        el(
          'div',
          { className: 'handoff-grid' },
          WEB_HANDOFFS.map((h) =>
            el('a', {
              href: safeExternalUrl(h.url),
              target: '_blank',
              rel: 'noopener noreferrer',
              className: 'handoff-link',
              textContent: `${h.name} ↗`,
            })
          )
        ),
        el('button', {
          type: 'button',
          className: 'btn-primary',
          textContent: state.councilBusy ? 'Querying…' : 'Ask Council',
          disabled: state.councilBusy,
          onClick: () => runCouncil(promptInput.value),
        }),
      ]),
    ])
  );

  if (state.councilResult) {
    const cr = state.councilResult;
    const responses = cr.responses || cr.results || [];
    const synth = cr.synthesis && typeof cr.synthesis === 'object' ? cr.synthesis : null;

    if (synth && synth.summary) {
      container.appendChild(
        el('article', { className: 'card-elevated' }, [
          el('div', { className: 'msg-meta' }, [
            el('span', { textContent: `CONSENSUS SYNTHESIS • ${synth.providerName || synth.provider || 'Council'}` }),
            el('span', {
              className: `pill-tag ${cr.degraded ? 'amber' : 'mint'}`,
              textContent: `${cr.completedCount ?? 0}/${cr.totalRequested ?? responses.length} responded`,
            }),
          ]),
          el('p', { className: 'msg-text', textContent: synth.summary }),
        ])
      );
    }

    const grid = el('div', { className: 'grid-auto' });
    if (Array.isArray(responses) && responses.length > 0) {
      for (const r of responses) {
        const isOk = r.status ? r.status === 'ok' : r.ok !== false;
        grid.appendChild(
          el('article', { className: 'card' }, [
            el('div', { className: 'msg-meta' }, [
              el('span', { textContent: r.name || r.platformName || r.platform || r.provider || 'Provider' }),
              el('span', { className: `pill-tag ${isOk ? 'mint' : 'coral'}`, textContent: isOk ? (r.model || 'Ready') : 'Unavailable' }),
            ]),
            el('p', { className: 'msg-text', textContent: r.reply || r.text || r.error || 'No response.' }),
          ])
        );
      }
      container.appendChild(grid);
    } else {
      container.appendChild(
        el('div', { className: 'card' }, [
          el('p', { className: 'msg-text', textContent: cr.error || synth?.summary || 'No council responses returned.' }),
        ])
      );
    }
  }
}

async function runCouncil(rawPrompt) {
  const prompt = String(rawPrompt || '').trim();
  if (!prompt || state.councilBusy) return;
  state.councilBusy = true;
  renderCouncilView();
  try {
    state.councilResult = await apiFetchJson('/v1/ai/council', {
      method: 'POST',
      body: JSON.stringify({ prompt, requestId: randomId('webcouncil') }),
    });
    await refreshQuota();
  } catch (err) {
    state.councilResult = { error: err.message, responses: [] };
  } finally {
    state.councilBusy = false;
    renderCouncilView();
  }
}

/* ---------- Module 4: Flights ---------- */
function renderFlightsView() {
  const container = document.getElementById('view-flights');
  if (!container) return;
  clearNode(container);

  const originInput = el('input', { type: 'text', className: 'field-input', value: 'SFO', maxlength: 3, 'aria-label': 'Origin IATA code' });
  const destInput = el('input', { type: 'text', className: 'field-input', value: 'JFK', maxlength: 3, 'aria-label': 'Destination IATA code' });
  const defaultDate = new Date(Date.now() + 14 * 86400000).toISOString().slice(0, 10);
  const dateInput = el('input', { type: 'date', className: 'field-input', value: defaultDate, 'aria-label': 'Departure date' });
  const cabinSelect = el('select', { className: 'field-select', 'aria-label': 'Cabin class' }, [
    el('option', { value: 'Economy', textContent: 'Economy' }),
    el('option', { value: 'Premium Economy', textContent: 'Premium Economy' }),
    el('option', { value: 'Business', textContent: 'Business' }),
    el('option', { value: 'First', textContent: 'First' }),
  ]);

  container.appendChild(
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title', textContent: 'Live Flight Search (Duffel)' }),
      el('p', { className: 'card-subtitle', textContent: 'Searches live offers through your Neon-AI backend proxy. Zero third-party credentials touch the browser.' }),
      el('div', { className: 'form-row' }, [
        el('label', { className: 'field-label' }, ['From (IATA)', originInput]),
        el('label', { className: 'field-label' }, ['To (IATA)', destInput]),
        el('label', { className: 'field-label' }, ['Departure', dateInput]),
        el('label', { className: 'field-label' }, ['Cabin', cabinSelect]),
        el('button', {
          type: 'button',
          className: 'btn-primary',
          textContent: state.flightBusy ? 'Searching…' : 'Search Flights',
          disabled: state.flightBusy,
          onClick: () =>
            searchFlights({
              originCode: originInput.value.trim().toUpperCase(),
              destCode: destInput.value.trim().toUpperCase(),
              departureDate: dateInput.value,
              cabinClass: cabinSelect.value,
              adults: 1,
            }),
        }),
      ]),
    ])
  );

  if (state.flightOffers.length > 0) {
    const tbody = el('tbody');
    for (const offer of state.flightOffers) {
      tbody.appendChild(
        el('tr', {}, [
          el('td', { textContent: `${offer.carrierName || offer.carrierCode || 'Airline'} ${offer.flightNumber || ''}`.trim() }),
          el('td', { className: 'mono', textContent: `${offer.originCode || ''} → ${offer.destCode || ''}` }),
          el('td', { className: 'mono', textContent: offer.departureTime || offer.departureDate || '' }),
          el('td', { textContent: offer.cabinClass || 'Economy' }),
          el('td', { className: 'mono', textContent: formatCents(offer.amountCents || offer.totalAmountCents || 0, offer.currency || 'USD') }),
        ])
      );
    }
    container.appendChild(
      el('div', { className: 'table-wrap' }, [
        el('table', {}, [
          el('thead', {}, [
            el('tr', {}, ['Carrier', 'Route', 'Departure', 'Cabin', 'Fare'].map((h) => el('th', { textContent: h }))),
          ]),
          tbody,
        ]),
      ])
    );
  }
}

async function searchFlights(body) {
  state.flightBusy = true;
  renderFlightsView();
  try {
    const res = await apiFetchJson('/v1/flights/offers/search', {
      method: 'POST',
      body: JSON.stringify(body),
    });
    state.flightOffers = Array.isArray(res?.offers) ? res.offers : [];
    if (state.flightOffers.length === 0) showToast('No matching flight offers returned.');
  } catch (err) {
    state.flightOffers = [];
    showToast(err.message, 'err');
  } finally {
    state.flightBusy = false;
    renderFlightsView();
  }
}

/* ---------- Module 5: Football Kingdom ---------- */
const FOOTBALL_FALLBACK_COMPETITIONS = [
  { code: 'PL', name: 'Premier League' },
  { code: 'PD', name: 'La Liga' },
  { code: 'SA', name: 'Serie A' },
  { code: 'BL1', name: 'Bundesliga' },
  { code: 'FL1', name: 'Ligue 1' },
  { code: 'CL', name: 'UEFA Champions League' },
  { code: 'DED', name: 'Eredivisie' },
  { code: 'PPL', name: 'Primeira Liga' },
  { code: 'MLS', name: 'MLS' },
  { code: 'BRA', name: 'Brasileirão Série A' },
  { code: 'ARG', name: 'Liga Profesional' },
  { code: 'TUR', name: 'Süper Lig' },
  { code: 'KSA', name: 'Saudi Pro League' },
  { code: 'JPN', name: 'J.League' },
  { code: 'FAC', name: 'English FA Cup' },
];

function isLiveMatchStatus(status) {
  return status === 'LIVE' || status === 'IN_PLAY' || status === 'PAUSED';
}

function formatMatchKickoff(iso) {
  if (!iso) return 'TBD';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return String(iso);
  try {
    return new Intl.DateTimeFormat(undefined, {
      month: 'short',
      day: 'numeric',
      hour: 'numeric',
      minute: '2-digit',
    }).format(d);
  } catch {
    return iso.slice(0, 16).replace('T', ' ');
  }
}

function renderTeamNode(name, crestUrl, isAway) {
  const safeCrest = safeExternalUrl(crestUrl);
  const children = [];
  if (!isAway && safeCrest) {
    children.push(el('img', { src: safeCrest, alt: '', className: 'team-crest', loading: 'lazy', referrerpolicy: 'no-referrer' }));
  }
  children.push(el('span', { className: 'match-team-name', textContent: name }));
  if (isAway && safeCrest) {
    children.push(el('img', { src: safeCrest, alt: '', className: 'team-crest', loading: 'lazy', referrerpolicy: 'no-referrer' }));
  }
  return el('div', { className: `match-team${isAway ? ' away' : ''}` }, children);
}

function renderFootballView() {
  const container = document.getElementById('view-football');
  if (!container) return;
  clearNode(container);

  const codeSelect = el(
    'select',
    {
      className: 'field-select',
      'aria-label': 'Competition',
      onChange: (e) => {
        state.footballCode = e.target.value;
        state.footballEventsByMatch = {};
      },
    },
    (state.footballCompetitions.length ? state.footballCompetitions : FOOTBALL_FALLBACK_COMPETITIONS).map((c) =>
      el('option', { value: c.code, textContent: `${c.code} — ${c.name || c.code}` })
    )
  );
  codeSelect.value = state.footballCode;

  container.appendChild(
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title', textContent: 'Football Kingdom — Games & Standings' }),
      el('p', {
        className: 'card-subtitle',
        textContent: state.footballSource
          ? `Live fixtures, scores, and tables from backend (/v1/football • source: ${state.footballSource}).`
          : 'Live games, scores, match events, and league tables loaded from your backend /v1/football routes.',
      }),
      el('div', { className: 'form-row' }, [
        el('label', { className: 'field-label' }, ['League / Cup', codeSelect]),
        el('button', {
          type: 'button',
          className: 'btn-primary',
          textContent: state.footballBusy ? 'Loading…' : 'Load Games & Table',
          disabled: state.footballBusy,
          onClick: () => loadFootball(state.footballCode),
        }),
      ]),
    ])
  );

  // Games & Fixtures section
  const allMatches = state.footballMatches;
  const liveCount = allMatches.filter((m) => isLiveMatchStatus(m.status)).length;
  const upcomingCount = allMatches.filter((m) => m.status === 'SCHEDULED' || m.status === 'TIMED').length;
  const finishedCount = allMatches.filter((m) => m.status === 'FINISHED').length;

  const filteredMatches = allMatches.filter((m) => {
    if (state.footballFilter === 'LIVE') return isLiveMatchStatus(m.status);
    if (state.footballFilter === 'UPCOMING') return m.status === 'SCHEDULED' || m.status === 'TIMED';
    if (state.footballFilter === 'FINISHED') return m.status === 'FINISHED';
    return true;
  });

  const filterBar = el(
    'div',
    { className: 'filter-row', role: 'group', 'aria-label': 'Filter games by status' },
    [
      { id: 'ALL', label: `All (${allMatches.length})` },
      { id: 'LIVE', label: `Live (${liveCount})` },
      { id: 'UPCOMING', label: `Upcoming (${upcomingCount})` },
      { id: 'FINISHED', label: `Finished (${finishedCount})` },
    ].map((tab) =>
      el('button', {
        type: 'button',
        className: 'filter-pill',
        'aria-pressed': String(state.footballFilter === tab.id),
        textContent: tab.label,
        onClick: () => {
          state.footballFilter = tab.id;
          renderFootballView();
        },
      })
    )
  );

  const gamesSection = el('div', { className: 'card' }, [
    el('div', { className: 'msg-meta' }, [
      el('h3', { className: 'card-title', textContent: 'Games & Fixtures' }),
      filterBar,
    ]),
  ]);

  if (allMatches.length === 0) {
    gamesSection.appendChild(
      el('p', {
        className: 'card-subtitle',
        textContent: state.footballBusy
          ? 'Fetching latest fixtures and scores…'
          : 'Tap "Load Games & Table" to view live, upcoming, and finished matches for this competition.',
      })
    );
  } else if (filteredMatches.length === 0) {
    gamesSection.appendChild(
      el('p', {
        className: 'card-subtitle',
        textContent: `No ${state.footballFilter.toLowerCase()} matches found for ${state.footballCode}. Try another filter.`,
      })
    );
  } else {
    const grid = el('div', { className: 'matches-grid' });
    for (const m of filteredMatches) {
      const isLive = isLiveMatchStatus(m.status);
      const isFinished = m.status === 'FINISHED';
      const hasScore = m.homeScore !== null && m.homeScore !== undefined && m.awayScore !== null && m.awayScore !== undefined;
      const badgeTone = isLive ? 'coral' : isFinished ? 'mint' : 'blue';
      const badgeText = isLive
        ? (m.clock ? `LIVE ${m.clock}` : 'LIVE')
        : isFinished
          ? 'FT'
          : 'SCHEDULED';
      const scoreText = hasScore && (isLive || isFinished) ? `${m.homeScore} – ${m.awayScore}` : 'vs';
      const matchKey = String(m.matchId || '');
      const cachedEvents = matchKey ? state.footballEventsByMatch[matchKey] : null;
      const loadingEvents = matchKey && state.footballEventsLoading === matchKey;

      const cardChildren = [
        el('div', { className: 'match-meta-row' }, [
          el('span', { textContent: formatMatchKickoff(m.utcDate) }),
          el('span', { className: `pill-tag ${badgeTone}`, textContent: badgeText }),
        ]),
        el('div', { className: 'match-scoreboard' }, [
          renderTeamNode(m.homeTeam || 'Home', m.homeCrestUrl, false),
          el('div', { className: 'match-score-box', textContent: scoreText }),
          renderTeamNode(m.awayTeam || 'Away', m.awayCrestUrl, true),
        ]),
        el('div', { className: 'match-footer' }, [
          el('span', { textContent: m.venue || (m.matchday ? `Matchday ${m.matchday}` : m.stage || '') }),
          matchKey && (isLive || isFinished)
            ? el('button', {
                type: 'button',
                className: 'pill-tag',
                textContent: loadingEvents ? 'Loading…' : cachedEvents ? 'Hide Events' : 'Match Events',
                disabled: Boolean(loadingEvents),
                onClick: () => toggleMatchEvents(state.footballCode, matchKey),
              })
            : null,
        ]),
      ];

      if (Array.isArray(cachedEvents)) {
        const list = el('ul', { className: 'match-events-list' });
        if (cachedEvents.length === 0) {
          list.appendChild(el('li', { textContent: 'No detailed match events available from provider.' }));
        } else {
          for (const ev of cachedEvents.slice(0, 14)) {
            const sideLabel = ev.teamSide === 'HOME' ? 'H' : ev.teamSide === 'AWAY' ? 'A' : '';
            list.appendChild(
              el('li', {
                textContent: `${ev.minute || '•'} ${sideLabel ? `[${sideLabel}] ` : ''}${ev.detail || ev.type || ''}`,
              })
            );
          }
        }
        cardChildren.push(list);
      }

      grid.appendChild(el('article', { className: `match-card${isLive ? ' is-live' : ''}` }, cardChildren));
    }
    gamesSection.appendChild(grid);
  }
  container.appendChild(gamesSection);

  // League Standings section
  if (state.footballStandings.length > 0) {
    const tbody = el('tbody');
    for (const row of state.footballStandings.slice(0, 20)) {
      const safeCrest = safeExternalUrl(row.crestUrl);
      tbody.appendChild(
        el('tr', {}, [
          el('td', { className: 'mono', textContent: String(row.position ?? '') }),
          el('td', {}, [
            el('div', { className: 'match-team' }, [
              safeCrest ? el('img', { src: safeCrest, alt: '', className: 'team-crest', loading: 'lazy', referrerpolicy: 'no-referrer' }) : null,
              el('span', { textContent: row.teamName || row.shortName || row.team?.name || '' }),
            ]),
          ]),
          el('td', { className: 'mono', textContent: String(row.played ?? row.playedGames ?? '') }),
          el('td', { className: 'mono', textContent: String(row.won ?? '') }),
          el('td', { className: 'mono', textContent: String(row.draw ?? '') }),
          el('td', { className: 'mono', textContent: String(row.lost ?? '') }),
          el('td', { className: 'mono', textContent: String(row.goalDifference ?? '') }),
          el('td', { className: 'mono', textContent: String(row.points ?? '') }),
        ])
      );
    }
    container.appendChild(
      el('div', { className: 'card' }, [
        el('h3', { className: 'card-title', textContent: 'League Standings' }),
        el('div', { className: 'table-wrap' }, [
          el('table', {}, [
            el('thead', {}, [
              el('tr', {}, ['#', 'Club', 'P', 'W', 'D', 'L', 'GD', 'Pts'].map((h) => el('th', { textContent: h }))),
            ]),
            tbody,
          ]),
        ]),
      ])
    );
  }
}

async function toggleMatchEvents(code, matchId) {
  if (state.footballEventsByMatch[matchId]) {
    delete state.footballEventsByMatch[matchId];
    renderFootballView();
    return;
  }
  state.footballEventsLoading = matchId;
  renderFootballView();
  try {
    const res = await apiFetchJson(
      `/v1/football/competitions/${encodeURIComponent(code)}/matches/${encodeURIComponent(matchId)}/events`
    );
    state.footballEventsByMatch[matchId] = Array.isArray(res?.events) ? res.events : [];
  } catch (err) {
    state.footballEventsByMatch[matchId] = [];
    showToast(err.message || 'Could not load match events.', 'err');
  } finally {
    state.footballEventsLoading = '';
    renderFootballView();
  }
}

async function loadFootball(code) {
  state.footballBusy = true;
  state.footballEventsByMatch = {};
  renderFootballView();
  try {
    const [comps, matchesRes, standingsRes] = await Promise.allSettled([
      apiFetchJson('/v1/football/competitions'),
      apiFetchJson(`/v1/football/competitions/${encodeURIComponent(code)}/matches`),
      apiFetchJson(`/v1/football/competitions/${encodeURIComponent(code)}/standings`),
    ]);
    if (comps.status === 'fulfilled' && Array.isArray(comps.value?.competitions)) {
      state.footballCompetitions = comps.value.competitions;
    }
    if (matchesRes.status === 'fulfilled') {
      state.footballMatches = Array.isArray(matchesRes.value?.matches) ? matchesRes.value.matches : [];
      state.footballSource = matchesRes.value?.source || state.footballSource;
    } else {
      state.footballMatches = [];
    }
    if (standingsRes.status === 'fulfilled') {
      const table = standingsRes.value?.table || standingsRes.value?.standings?.[0]?.table || [];
      state.footballStandings = Array.isArray(table) ? table : [];
      state.footballSource = standingsRes.value?.source || state.footballSource;
    } else {
      state.footballStandings = [];
    }
    if (matchesRes.status === 'rejected' && standingsRes.status === 'rejected') {
      throw matchesRes.reason || standingsRes.reason;
    }
  } catch (err) {
    state.footballMatches = [];
    state.footballStandings = [];
    showToast(err.message || 'Sign in to load football games and standings.', 'err');
  } finally {
    state.footballBusy = false;
    renderFootballView();
  }
}

/* ---------- Module 6: Neon Pay Wallet & Sandbox Checkout ---------- */
function renderWalletView() {
  const container = document.getElementById('view-wallet');
  if (!container) return;
  clearNode(container);

  const balanceText = state.wallet
    ? formatCents(state.wallet.balanceCents, state.wallet.currency || 'USD')
    : '$0.00';

  const merchantInput = el('input', {
    type: 'text',
    className: 'field-input',
    value: 'neon_store_sandbox',
    'aria-label': 'Merchant ID',
  });
  const amountInput = el('input', {
    type: 'text',
    inputMode: 'decimal',
    className: 'field-input',
    value: '25.00',
    'aria-label': 'Amount in USD',
  });

  container.appendChild(
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card-elevated' }, [
        el('div', { className: 'msg-meta' }, [
          el('span', { textContent: 'NEON PAY • SANDBOX LEDGER' }),
          el('span', { className: 'pill-tag mint', textContent: state.wallet?.status || 'INTERNAL ONLY' }),
        ]),
        el('div', { className: 'stat-value', textContent: balanceText }),
        el('p', { className: 'card-subtitle', textContent: state.authToken ? 'Atomic double-entry virtual balance (no real card PANs or bank payouts).' : 'Sign in via Account to view your balance and submit sandbox payments.' }),
        el('button', {
          type: 'button',
          className: 'btn-secondary',
          textContent: state.walletBusy ? 'Refreshing…' : 'Refresh Wallet',
          disabled: !state.authToken || state.walletBusy,
          onClick: refreshWalletData,
        }),
      ]),
      el('div', { className: 'card' }, [
        el('h2', { className: 'card-title', textContent: 'Merchant Checkout' }),
        el('p', { className: 'card-subtitle', textContent: 'Protected by confirmation dialog, idempotency keys, and HMAC-signed receipts.' }),
        el('div', { className: 'form-row' }, [
          el('label', { className: 'field-label' }, ['Merchant ID', merchantInput]),
          el('label', { className: 'field-label' }, ['Amount (USD)', amountInput]),
        ]),
        el('div', { style: undefined, className: 'composer-actions' }, [
          state.pendingPaymentKey
            ? el('button', {
                type: 'button',
                className: 'btn-secondary',
                textContent: 'Safe Retry (Same Key)',
                onClick: () => submitWalletPayment(merchantInput.value, amountInput.value, state.pendingPaymentKey),
              })
            : el('span'),
          el('button', {
            type: 'button',
            className: 'btn-primary',
            textContent: 'Review & Pay',
            disabled: !state.authToken || state.walletBusy,
            onClick: () => {
              const cents = parseDollarsToCents(amountInput.value);
              if (!cents) {
                showToast('Enter a valid amount like 25.00.', 'err');
                return;
              }
              const merchant = merchantInput.value.trim().toLowerCase();
              const idemKey = state.pendingPaymentKey || randomId('pay');
              openConfirmModal(
                'Confirm Sandbox Payment',
                `Pay ${formatCents(cents)} USD from your internal Neon-AI wallet to "${merchant}"?\n\nUses the atomic sandbox double-entry ledger (no real money moved).`,
                () => submitWalletPayment(merchant, amountInput.value, idemKey)
              );
            },
          }),
        ]),
      ]),
    ])
  );

  if (state.lastPaymentReceipt) {
    const r = state.lastPaymentReceipt;
    container.appendChild(
      el('div', { className: 'card' }, [
        el('div', { className: 'msg-meta' }, [
          el('span', { textContent: r.status === 'APPROVED' ? 'APPROVED RECEIPT' : `DECLINED (${r.declineCode || r.responseCode || ''})` }),
          el('span', { className: `pill-tag ${r.status === 'APPROVED' ? 'mint' : 'amber'}`, textContent: r.replayed ? 'REPLAYED' : (r.status || 'DONE') }),
        ]),
        el('p', { className: 'mono', textContent: `${formatCents(r.amountCents || 0, r.currency || 'USD')} → ${r.merchantId || ''} • Txn: ${r.transactionId || r.paymentId || ''}` }),
        r.receiptId ? el('p', { className: 'card-subtitle mono', textContent: `Receipt: ${r.receiptId}` }) : null,
      ])
    );
  }

  if (state.walletLedger.length > 0) {
    const tbody = el('tbody');
    for (const tx of state.walletLedger.slice(0, 15)) {
      tbody.appendChild(
        el('tr', {}, [
          el('td', { className: 'mono', textContent: tx.transactionId || tx.id || '' }),
          el('td', { textContent: tx.entryType || tx.type || '' }),
          el('td', { className: 'mono', textContent: formatCents(tx.amountCents || 0, tx.currency || 'USD') }),
          el('td', { textContent: tx.createdAtIso || tx.createdAt || '' }),
        ])
      );
    }
    container.appendChild(
      el('div', { className: 'table-wrap' }, [
        el('table', {}, [
          el('thead', {}, [
            el('tr', {}, ['Transaction', 'Type', 'Amount', 'Timestamp'].map((h) => el('th', { textContent: h }))),
          ]),
          tbody,
        ]),
      ])
    );
  }
}

async function refreshWalletData() {
  if (!state.authToken) return;
  state.walletBusy = true;
  try {
    const [walletRes, txRes] = await Promise.allSettled([
      apiFetchJson('/api/v1/wallets/me'),
      apiFetchJson('/api/v1/wallets/me/transactions'),
    ]);
    if (walletRes.status === 'fulfilled') state.wallet = walletRes.value?.wallet || walletRes.value;
    if (txRes.status === 'fulfilled') state.walletLedger = txRes.value?.transactions || [];
  } finally {
    state.walletBusy = false;
    if (state.activeModule === 'wallet') renderWalletView();
  }
}

async function submitWalletPayment(merchantId, rawAmount, idempotencyKey) {
  const amountCents = parseDollarsToCents(rawAmount);
  if (!amountCents) return;
  state.walletBusy = true;
  state.pendingPaymentKey = idempotencyKey;
  renderWalletView();
  try {
    const res = await apiFetchJson('/api/v1/payments', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify({
        merchantId: String(merchantId || 'neon_store_sandbox').trim().toLowerCase(),
        amountCents,
        currency: 'USD',
        paymentMethod: 'INTERNAL_WALLET',
        idempotencyKey,
      }),
    });
    state.lastPaymentReceipt = res?.receipt || res;
    state.pendingPaymentKey = '';
    showToast(`Payment ${state.lastPaymentReceipt?.status || 'processed'}!`, 'ok');
    await refreshWalletData();
  } catch (err) {
    if (err.data?.declineCode || err.status === 402 || err.status === 422) {
      state.pendingPaymentKey = '';
      state.lastPaymentReceipt = { status: 'DECLINED', declineCode: err.data?.declineCode || String(err.status), amountCents, merchantId };
    } else {
      showToast(`${err.message} — use Safe Retry to reuse the same key.`, 'err');
    }
  } finally {
    state.walletBusy = false;
    renderWalletView();
  }
}

/* ---------- Module 7: Prompt Lab ---------- */
function renderLabView() {
  const container = document.getElementById('view-lab');
  if (!container) return;
  clearNode(container);

  const area = el('textarea', {
    className: 'field-textarea',
    rows: 4,
    placeholder: 'Describe an app, architecture, workflow, or launch plan to generate a structured blueprint…',
    'aria-label': 'Blueprint description',
  });

  container.appendChild(
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title', textContent: 'Prompt Lab Blueprint Generator' }),
      el('p', { className: 'card-subtitle', textContent: 'Generates structured technical blueprints through /v1/ai/chat with clear sections.' }),
      area,
      el('div', { className: 'composer-actions' }, [
        el('span', { className: 'badge-pill', textContent: 'Keyboard friendly • ⌘K / Ctrl+K' }),
        el('button', {
          type: 'button',
          className: 'btn-primary',
          textContent: state.labBusy ? 'Generating…' : 'Generate Blueprint',
          disabled: state.labBusy,
          onClick: () => runLabBlueprint(area.value),
        }),
      ]),
    ])
  );

  if (state.labOutput) {
    container.appendChild(
      el('div', { className: 'card' }, [
        el('div', { className: 'msg-meta' }, [
          el('span', { textContent: 'GENERATED BLUEPRINT' }),
          el('button', { type: 'button', className: 'pill-tag', textContent: 'Copy', onClick: () => copyText(state.labOutput) }),
        ]),
        el('p', { className: 'msg-text', textContent: state.labOutput }),
      ])
    );
  }
}

async function runLabBlueprint(raw) {
  const desc = String(raw || '').trim();
  if (!desc || state.labBusy) return;
  state.labBusy = true;
  renderLabView();
  try {
    const res = await apiFetchJson('/v1/ai/chat', {
      method: 'POST',
      body: JSON.stringify({
        prompt: `Create a structured, actionable engineering blueprint with Goals, Architecture, Security Checklist, Cross-Device UX, and Next Steps for:\n${desc}`,
        requestId: randomId('weblab'),
      }),
    });
    state.labOutput = res?.text || res?.reply || 'Blueprint returned empty.';
    await refreshQuota();
  } catch (err) {
    state.labOutput = `Error: ${err.message}`;
  } finally {
    state.labBusy = false;
    renderLabView();
  }
}

/* ---------- Module 8: Engine & Compatibility Status ---------- */
function renderEngineView() {
  const container = document.getElementById('view-engine');
  if (!container) return;
  clearNode(container);

  const s = state.status;
  container.appendChild(
    el('div', { className: 'grid-3' }, [
      el('div', { className: 'card' }, [
        el('span', { className: 'quota-label', textContent: 'Environment' }),
        el('div', { className: 'stat-value', textContent: s?.ok ? 'ONLINE' : 'OFFLINE' }),
        el('p', { className: 'card-subtitle mono', textContent: `${detectDeviceLabel()} • ${window.innerWidth}×${window.innerHeight}px` }),
      ]),
      el('div', { className: 'card' }, [
        el('span', { className: 'quota-label', textContent: 'AI Providers Ready' }),
        el('div', { className: 'stat-value', textContent: String(s?.readiness?.aiCouncilReadyCount ?? 0) }),
        el('p', { className: 'card-subtitle', textContent: 'Keys stay strictly server-side' }),
      ]),
      el('div', { className: 'card' }, [
        el('span', { className: 'quota-label', textContent: 'Daily Free Limit' }),
        el('div', { className: 'stat-value', textContent: String(s?.freePlan?.dailyLimit ?? 20) }),
        el('p', { className: 'card-subtitle', textContent: `Storage: ${s?.flights?.storageMode || 'sqlite'}` }),
      ]),
    ])
  );

  const providerGrid = el('div', { className: 'grid-auto' });
  for (const p of state.providers) {
    const circuit = p.circuitState || p.health?.circuitState || '';
    const tone = !p.configured ? '' : circuit === 'open' ? 'coral' : circuit === 'half_open' ? 'amber' : 'mint';
    const statusText = !p.configured ? 'Unconfigured' : circuit && circuit !== 'closed' ? `Circuit: ${circuit}` : 'Healthy';
    providerGrid.appendChild(
      el('div', { className: 'card' }, [
        el('div', { className: 'msg-meta' }, [
          el('span', { textContent: p.name || p.label || p.id }),
          el('span', { className: `pill-tag ${tone}`, textContent: statusText }),
        ]),
        el('p', { className: 'card-subtitle mono', textContent: p.model || p.defaultModel || 'Default model' }),
      ])
    );
  }
  if (state.providers.length > 0) container.appendChild(providerGrid);

  container.appendChild(
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title', textContent: 'Cross-Device Access & Shortcuts' }),
      el('p', { className: 'card-subtitle', textContent: `Shortcuts: ${isApplePlatform ? '⌘K' : 'Ctrl+K'} Quick Jump • ${isApplePlatform ? '⌘1–8' : 'Alt+1–8'} Switch Module • Esc Close Dialog • Enter Send Chat` }),
      el('button', {
        type: 'button',
        className: 'btn-secondary',
        textContent: 'Refresh Backend Status',
        onClick: refreshBackendStatus,
      }),
    ])
  );
}

/* ---------- Modals: Command Palette, Account, Confirm ---------- */
function openCommandPalette() {
  const modal = document.getElementById('cmd-modal');
  const input = document.getElementById('cmd-search-input');
  if (!modal || !input) return;
  modal.hidden = false;
  input.value = '';
  renderCommandOptions('');
  input.focus();
}

function closeCommandPalette() {
  const modal = document.getElementById('cmd-modal');
  if (modal) modal.hidden = true;
}

function renderCommandOptions(query) {
  const list = document.getElementById('cmd-results');
  if (!list) return;
  clearNode(list);
  const q = String(query || '').trim().toLowerCase();
  const items = [
    ...MODULES.map((m) => ({
      title: `${m.icon} ${m.label}`,
      hint: `${isApplePlatform ? '⌘' : 'Alt+'}${m.key}`,
      run: () => selectModule(m.id),
    })),
    { title: '◐ Cycle Theme (Auto / Dark / Light)', hint: 'Theme', run: cycleTheme },
    { title: '🔑 Account & Backend Connection', hint: 'Auth', run: openAccountModal },
    { title: '↻ Refresh Backend Status', hint: 'Sync', run: refreshBackendStatus },
  ].filter((item) => !q || item.title.toLowerCase().includes(q));

  for (const item of items) {
    list.appendChild(
      el('li', {}, [
        el('button', {
          type: 'button',
          className: 'cmd-option',
          onClick: () => {
            closeCommandPalette();
            item.run();
          },
        }, [
          el('span', { textContent: item.title }),
          el('span', { className: 'kbd-hint', textContent: item.hint }),
        ]),
      ])
    );
  }
}

function openAccountModal() {
  const modal = document.getElementById('account-modal');
  const body = document.getElementById('account-modal-body');
  if (!modal || !body) return;
  clearNode(body);

  const urlInput = el('input', {
    type: 'url',
    className: 'field-input',
    value: state.backendBaseUrl,
    placeholder: 'Leave blank for same-origin backend (recommended)',
    'aria-label': 'Custom HTTPS backend URL',
  });
  const tokenInput = el('input', {
    type: 'password',
    className: 'field-input',
    value: '',
    placeholder: 'Paste short-lived Firebase ID token or session token',
    autocomplete: 'off',
    'aria-label': 'Bearer token',
  });

  body.appendChild(
    el('p', {
      className: 'card-subtitle',
      textContent: 'Tokens stay strictly in JavaScript memory for this tab and are never written to localStorage, sessionStorage, or cookies.',
    })
  );
  body.appendChild(el('label', { className: 'field-label' }, ['Backend URL (optional HTTPS override)', urlInput]));
  body.appendChild(el('label', { className: 'field-label' }, ['Bearer Token (kept in memory only)', tokenInput]));

  const actions = el('div', { className: 'modal-actions' }, [
    state.authToken
      ? el('button', {
          type: 'button',
          className: 'btn-danger',
          textContent: 'Sign Out',
          onClick: async () => {
            try {
              await apiFetchJson('/v1/auth/revoke', { method: 'POST' });
            } catch {
              // Proceed clearing local memory
            }
            state.authToken = '';
            state.accountId = '';
            state.quota = null;
            state.wallet = null;
            updateAuthIndicators();
            updateStatusSidebar();
            modal.hidden = true;
            showToast('Signed out and cleared in-memory token.');
          },
        })
      : null,
    el('button', {
      type: 'button',
      className: 'btn-primary',
      textContent: 'Save & Verify',
      onClick: async () => {
        const candidateUrl = urlInput.value.trim();
        if (candidateUrl) {
          try {
            const parsed = new URL(candidateUrl);
            const isLocal = parsed.hostname === 'localhost' || parsed.hostname === '127.0.0.1';
            if (parsed.protocol !== 'https:' && !(parsed.protocol === 'http:' && isLocal)) {
              showToast('Backend URL must use HTTPS (or localhost for dev).', 'err');
              return;
            }
            state.backendBaseUrl = parsed.origin;
          } catch {
            showToast('Invalid backend URL.', 'err');
            return;
          }
        } else {
          state.backendBaseUrl = '';
        }

        const candidateToken = tokenInput.value.trim();
        if (candidateToken) {
          state.authToken = candidateToken;
          try {
            const me = await apiFetchJson('/v1/auth/me');
            state.accountId = me?.accountId || me?.uid || 'connected';
          } catch (err) {
            state.authToken = '';
            state.accountId = '';
            updateAuthIndicators();
            updateStatusSidebar();
            showToast(err?.message || 'Token rejected by backend.', 'err');
            return;
          }
        }
        updateAuthIndicators();
        modal.hidden = true;
        await refreshBackendStatus();
        showToast('Connection settings updated.', 'ok');
      },
    }),
  ]);
  body.appendChild(actions);
  modal.hidden = false;
  tokenInput.focus();
}

let confirmCallback = null;
function openConfirmModal(title, text, onConfirm) {
  const modal = document.getElementById('confirm-modal');
  document.getElementById('confirm-modal-title').textContent = title;
  document.getElementById('confirm-modal-text').textContent = text;
  confirmCallback = onConfirm;
  modal.hidden = false;
  document.getElementById('confirm-ok-btn').focus();
}

function closeConfirmModal() {
  const modal = document.getElementById('confirm-modal');
  if (modal) modal.hidden = true;
  confirmCallback = null;
}

async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text);
    showToast('Copied to clipboard', 'ok');
  } catch {
    showToast('Copy blocked by browser permissions.', 'err');
  }
}

function wireEvents() {
  document.getElementById('cmd-palette-trigger')?.addEventListener('click', openCommandPalette);
  document.getElementById('topbar-cmd-btn')?.addEventListener('click', openCommandPalette);
  document.getElementById('cmd-close-btn')?.addEventListener('click', closeCommandPalette);
  document.getElementById('cmd-search-input')?.addEventListener('input', (e) => renderCommandOptions(e.target.value));
  document.getElementById('theme-cycle-btn')?.addEventListener('click', cycleTheme);
  document.getElementById('topbar-theme-btn')?.addEventListener('click', cycleTheme);
  document.getElementById('account-open-btn')?.addEventListener('click', openAccountModal);
  document.getElementById('topbar-account-btn')?.addEventListener('click', openAccountModal);
  document.getElementById('account-close-btn')?.addEventListener('click', () => {
    document.getElementById('account-modal').hidden = true;
  });
  document.getElementById('confirm-close-btn')?.addEventListener('click', closeConfirmModal);
  document.getElementById('confirm-cancel-btn')?.addEventListener('click', closeConfirmModal);
  document.getElementById('confirm-ok-btn')?.addEventListener('click', () => {
    const fn = confirmCallback;
    closeConfirmModal();
    if (typeof fn === 'function') fn();
  });

  // Dismiss modals on backdrop click
  for (const id of ['cmd-modal', 'account-modal', 'confirm-modal']) {
    const m = document.getElementById(id);
    m?.addEventListener('click', (e) => {
      if (e.target === m) m.hidden = true;
    });
  }

  // Global keyboard shortcuts (MacBook Cmd+K / Windows Ctrl+K / Esc / module hotkeys)
  window.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') {
      closeCommandPalette();
      closeConfirmModal();
      document.getElementById('account-modal').hidden = true;
      return;
    }
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
      e.preventDefault();
      openCommandPalette();
      return;
    }
    if (((isApplePlatform && e.metaKey) || (!isApplePlatform && e.altKey)) && !e.shiftKey && !e.ctrlKey) {
      const mod = MODULES.find((m) => m.key === e.key);
      if (mod) {
        e.preventDefault();
        selectModule(mod.id);
      }
    }
  });

  // System theme live sync when Auto is selected
  window.matchMedia?.('(prefers-color-scheme: dark)').addEventListener?.('change', () => {
    if (state.themePref === 'auto') applyTheme();
  });

  // Online / Offline indicator
  const syncOnline = () => {
    const banner = document.getElementById('offline-banner');
    if (banner) banner.hidden = navigator.onLine;
    updateStatusSidebar();
  };
  window.addEventListener('online', () => { syncOnline(); refreshBackendStatus(); });
  window.addEventListener('offline', syncOnline);
  syncOnline();

  // PWA install prompt (Chrome / Edge / Android / Chromebook)
  window.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault();
    state.installPromptEvent = e;
    const btn = document.getElementById('install-pwa-btn');
    if (btn) btn.hidden = false;
  });
  document.getElementById('install-pwa-btn')?.addEventListener('click', async () => {
    if (!state.installPromptEvent) return;
    state.installPromptEvent.prompt();
    await state.installPromptEvent.userChoice.catch(() => {});
    state.installPromptEvent = null;
    document.getElementById('install-pwa-btn').hidden = true;
  });

  // Update viewport dimensions live on resize/rotation
  window.addEventListener('resize', () => {
    if (state.activeModule === 'engine') renderEngineView();
  });
}

function init() {
  applyTheme();
  const shortcutLabel = document.getElementById('cmd-shortcut-label');
  if (shortcutLabel) shortcutLabel.textContent = isApplePlatform ? '⌘ K' : 'Ctrl K';
  const deviceHint = document.getElementById('device-hint-pill');
  if (deviceHint) deviceHint.textContent = detectDeviceLabel();
  updateAuthIndicators();
  wireEvents();

  const initialHash = window.location.hash.replace('#', '').trim();
  const initialModule = MODULES.some((m) => m.id === initialHash) ? initialHash : 'chat';
  selectModule(initialModule);

  refreshBackendStatus();

  if ('serviceWorker' in navigator && window.location.protocol !== 'file:') {
    navigator.serviceWorker.register('/sw.js', { scope: '/app' }).catch(() => {});
  }
}

init();
