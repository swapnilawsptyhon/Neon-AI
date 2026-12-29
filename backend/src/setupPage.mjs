import crypto from 'node:crypto';

export function renderSetupPage() {
  const nonce = crypto.randomBytes(16).toString('base64');
  const html = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Neon AI Backend Setup</title>
<style>
  :root {
    color-scheme: dark;
    --bg: #070A12;
    --surface: #111726;
    --surface-2: #0C111E;
    --border: #25314C;
    --text: #F2F5FA;
    --muted: #9BAAC4;
    --cyan: #35E8FF;
    --mint: #3DF5B0;
    --amber: #FFB347;
    --coral: #FF6B7B;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
    background: radial-gradient(circle at top right, #16223C 0%, var(--bg) 52%);
    color: var(--text);
    min-height: 100vh;
    padding: 28px 16px 64px;
  }
  .wrap { max-width: 780px; margin: 0 auto; }
  .hero {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 12px;
    flex-wrap: wrap;
    margin-bottom: 20px;
  }
  h1 { font-size: 24px; margin: 0; letter-spacing: -0.02em; }
  .sub { color: var(--muted); font-size: 14px; margin: 6px 0 0; line-height: 1.45; }
  .badge {
    padding: 6px 12px;
    border-radius: 99px;
    font-size: 12px;
    font-weight: 700;
    letter-spacing: 0.05em;
    border: 1px solid var(--border);
    background: var(--surface);
  }
  .badge.unlocked { color: var(--mint); border-color: #3DF5B066; background: #3DF5B01A; }
  .badge.locked { color: var(--amber); border-color: #FFB34766; background: #FFB3471A; }
  .badge.unclaimed { color: var(--cyan); border-color: #35E8FF66; background: #35E8FF1A; }
  .card {
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 18px;
    padding: 22px;
    margin-bottom: 16px;
  }
  .card h2 { font-size: 16px; margin: 0 0 8px; color: var(--cyan); }
  .card p { color: var(--muted); font-size: 13px; margin: 0 0 14px; line-height: 1.45; }
  .field { margin-bottom: 14px; }
  .field-head { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 6px; }
  label { font-size: 13px; font-weight: 600; color: var(--text); }
  .pill {
    font-size: 11px;
    font-weight: 700;
    padding: 2px 8px;
    border-radius: 99px;
    border: 1px solid var(--border);
    color: var(--muted);
  }
  .pill.vault { color: var(--mint); border-color: #3DF5B066; background: #3DF5B015; }
  .pill.file { color: var(--cyan); border-color: #35E8FF66; background: #35E8FF15; }
  .pill.env { color: var(--amber); border-color: #FFB34766; background: #FFB34715; }
  input {
    width: 100%;
    padding: 11px 13px;
    border-radius: 11px;
    border: 1px solid var(--border);
    background: var(--surface-2);
    color: var(--text);
    font-size: 14px;
    outline: none;
  }
  input:focus { border-color: var(--cyan); }
  .row { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
  .field-row { display: flex; gap: 8px; }
  .field-row input { flex: 1; }
  button {
    border: 0;
    border-radius: 11px;
    padding: 11px 18px;
    font-size: 14px;
    font-weight: 700;
    cursor: pointer;
    background: var(--mint);
    color: #071018;
  }
  button.secondary {
    background: transparent;
    color: var(--text);
    border: 1px solid var(--border);
  }
  button.danger {
    background: transparent;
    color: var(--coral);
    border: 1px solid #FF6B7B55;
    padding: 8px 12px;
    font-size: 12px;
  }
  button:disabled { opacity: 0.55; cursor: not-allowed; }
  .msg {
    padding: 11px 14px;
    border-radius: 12px;
    font-size: 13px;
    margin-bottom: 14px;
    border: 1px solid var(--border);
    display: none;
  }
  .msg.show { display: block; }
  .msg.ok { color: var(--mint); border-color: #3DF5B066; background: #3DF5B014; }
  .msg.err { color: var(--coral); border-color: #FF6B7B66; background: #FF6B7B14; }
  code { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; color: var(--cyan); }
</style>
</head>
<body>
  <div class="wrap">
    <div class="hero">
      <div>
        <h1>Neon AI Setup &amp; Neon Pay Console</h1>
        <p class="sub">Manage first-party Neon Pay vouchers, approve user top-up requests with zero external credentials, and configure optional AI or flight keys in your encrypted vault.</p>
      </div>
      <div id="stateBadge" class="badge">Loading…</div>
    </div>

    <div id="messageBox" class="msg" role="status" aria-live="polite"></div>
    <div id="app"></div>
  </div>

<script nonce="${nonce}">
(() => {
  // Short-lived bearer token lives strictly in memory (never localStorage/sessionStorage/cookies).
  let sessionToken = '';
  let lastStatus = null;

  const app = document.getElementById('app');
  const badge = document.getElementById('stateBadge');
  const msgBox = document.getElementById('messageBox');

  function showMessage(text, isError = false) {
    msgBox.textContent = text;
    msgBox.className = 'msg show ' + (isError ? 'err' : 'ok');
  }

  function clearMessage() {
    msgBox.textContent = '';
    msgBox.className = 'msg';
  }

  function el(tag, attrs = {}, children = []) {
    const node = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
      if (k === 'className') node.className = v;
      else if (k === 'text') node.textContent = v;
      else if (k === 'onClick') node.addEventListener('click', v);
      else if (k === 'onSubmit') node.addEventListener('submit', v);
      else node.setAttribute(k, String(v));
    }
    for (const child of children) {
      if (child) node.appendChild(child);
    }
    return node;
  }

  async function api(path, options = {}) {
    const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) };
    if (sessionToken) headers.Authorization = 'Bearer ' + sessionToken;
    const res = await fetch(path, { ...options, headers });
    let data = {};
    try { data = await res.json(); } catch {}
    if (!res.ok) throw new Error(data.error || ('Request failed (HTTP ' + res.status + ')'));
    return data;
  }

  function updateBadge(state) {
    const labels = {
      unclaimed: 'FIRST-RUN SETUP',
      locked: 'VAULT LOCKED',
      unlocked: 'VAULT UNLOCKED',
      env_managed: 'ADMIN TOKEN MANAGED',
      disabled: 'VAULT DISABLED',
    };
    badge.textContent = labels[state] || state.toUpperCase();
    badge.className = 'badge ' + state;
  }

  function renderClaimView() {
    const passInput = el('input', { type: 'password', autocomplete: 'new-password', placeholder: 'Choose an admin passphrase (min 10 characters)', required: 'required' });
    const confirmInput = el('input', { type: 'password', autocomplete: 'new-password', placeholder: 'Confirm admin passphrase', required: 'required' });
    const form = el('form', {
      onSubmit: async (e) => {
        e.preventDefault();
        clearMessage();
        if (passInput.value !== confirmInput.value) {
          showMessage('Passphrases do not match.', true);
          return;
        }
        try {
          const data = await api('/api/setup/claim', {
            method: 'POST',
            body: JSON.stringify({ passphrase: passInput.value }),
          });
          sessionToken = data.token;
          showMessage('Encrypted vault created and unlocked. Add your keys below.');
          await refresh();
        } catch (err) {
          showMessage(err.message, true);
        }
      },
    }, [
      el('div', { className: 'field' }, [el('label', { text: 'Admin Vault Passphrase' }), passInput]),
      el('div', { className: 'field' }, [el('label', { text: 'Confirm Passphrase' }), confirmInput]),
      el('button', { type: 'submit', text: 'Create Encrypted Vault' }),
    ]);

    app.replaceChildren(el('div', { className: 'card' }, [
      el('h2', { text: 'Step 1 — Claim Your Admin Vault' }),
      el('p', { text: 'This one-time setup locks your secrets in an AES-256-GCM encrypted file on the server. After claiming, this route locks permanently and requires your passphrase to unlock.' }),
      form,
    ]));
  }

  function renderUnlockView() {
    const passInput = el('input', { type: 'password', autocomplete: 'current-password', placeholder: 'Enter your vault passphrase', required: 'required' });
    const form = el('form', {
      onSubmit: async (e) => {
        e.preventDefault();
        clearMessage();
        try {
          const data = await api('/api/setup/unlock', {
            method: 'POST',
            body: JSON.stringify({ passphrase: passInput.value }),
          });
          sessionToken = data.token;
          showMessage('Vault unlocked. Secrets are now active in memory.');
          await refresh();
        } catch (err) {
          showMessage(err.message, true);
        }
      },
    }, [
      el('div', { className: 'field' }, [el('label', { text: 'Admin Vault Passphrase' }), passInput]),
      el('button', { type: 'submit', text: 'Unlock Vault' }),
    ]);

    app.replaceChildren(el('div', { className: 'card' }, [
      el('h2', { text: 'Unlock Encrypted Secret Vault' }),
      el('p', { text: 'Enter the passphrase you claimed during first-run setup to decrypt your keys into server memory and manage configuration. (Mounted files in secrets/ load automatically without unlocking.)' }),
      form,
    ]));
  }

  function renderEnvManagedSignIn() {
    const tokenInput = el('input', { type: 'password', placeholder: 'Enter ADMIN_API_TOKEN to view status' });
    const card = el('div', { className: 'card' }, [
      el('h2', { text: 'Managed by Secret File or Admin Token' }),
      el('p', { text: 'ADMIN_API_TOKEN is set in this environment, so first-run claiming is locked. You can still mount individual secret files in secrets/ or /run/secrets/ without environment variables.' }),
      el('div', { className: 'field' }, [el('label', { text: 'Admin Token (optional)' }), tokenInput]),
      el('button', {
        type: 'button',
        className: 'secondary',
        text: 'Refresh Status',
        onClick: async () => {
          sessionToken = tokenInput.value.trim();
          await refresh();
        },
      }),
    ]);
    app.replaceChildren(card);
  }

  async function renderEditorView(status) {
    let pendingRequests = [];
    try {
      const walletRes = await api('/api/setup/wallet', { method: 'GET' });
      pendingRequests = Array.isArray(walletRes.pendingRequests) ? walletRes.pendingRequests : [];
    } catch {
      pendingRequests = [];
    }

    const groups = new Map();
    for (const item of status.items) {
      if (!groups.has(item.group)) groups.set(item.group, []);
      groups.get(item.group).push(item);
    }

    const inputMap = new Map();
    const cards = [];

    const voucherOutput = el('div', { style: 'margin-top:10px;display:none' });
    const mintPreset = (cents) => el('button', {
      type: 'button',
      className: 'secondary',
      text: 'Mint $' + (cents / 100).toFixed(0) + ' Voucher',
      onClick: async () => {
        clearMessage();
        try {
          const data = await api('/api/setup/vouchers', {
            method: 'POST',
            body: JSON.stringify({ amountCents: cents, label: 'Neon Pay Console Voucher' }),
          });
          voucherOutput.textContent = 'One-time code created: ' + data.voucher.code + ' ($' + (data.voucher.amountCents / 100).toFixed(2) + ')';
          voucherOutput.style.display = 'block';
          voucherOutput.className = 'msg show ok';
        } catch (err) {
          showMessage(err.message, true);
        }
      },
    });

    const directAcctInput = el('input', { type: 'text', placeholder: 'Wallet ID (acct_...) or account ID' });
    const directAmtInput = el('input', { type: 'number', min: '1', max: '5000', placeholder: 'Amount USD (e.g. 20)' });
    const directCreditBtn = el('button', {
      type: 'button',
      text: 'Credit Wallet',
      onClick: async () => {
        clearMessage();
        const acct = directAcctInput.value.trim();
        const usd = Number(directAmtInput.value);
        if (!acct || !Number.isFinite(usd) || usd <= 0) {
          showMessage('Enter a Wallet ID and a positive USD amount.', true);
          return;
        }
        try {
          const res = await api('/api/setup/wallet/credit', {
            method: 'POST',
            body: JSON.stringify({ accountId: acct, amountCents: Math.round(usd * 100), description: 'Owner Console Credit' }),
          });
          directAmtInput.value = '';
          showMessage('Credited! New balance: $' + ((res.balanceCents || 0) / 100).toFixed(2));
        } catch (err) {
          showMessage(err.message, true);
        }
      },
    });

    const reqRows = pendingRequests.length === 0
      ? [el('p', { text: 'No pending Neon Pay top-up requests right now.' })]
      : pendingRequests.map((r) => el('div', { className: 'field-head', style: 'padding:8px 0;border-bottom:1px solid var(--border)' }, [
          el('div', {}, [
            el('div', { text: r.referenceCode + ' • $' + (r.amountCents / 100).toFixed(2) }),
            el('div', { className: 'sub', text: r.accountKey + (r.note ? ' • ' + r.note : '') }),
          ]),
          el('div', { className: 'row' }, [
            el('button', {
              type: 'button',
              text: 'Approve',
              onClick: async () => {
                clearMessage();
                try {
                  await api('/api/setup/wallet/requests/resolve', {
                    method: 'POST',
                    body: JSON.stringify({ requestId: r.requestId, approve: true }),
                  });
                  showMessage('Approved ' + r.referenceCode + ' ($' + (r.amountCents / 100).toFixed(2) + ')');
                  await refresh();
                } catch (err) {
                  showMessage(err.message, true);
                }
              },
            }),
            el('button', {
              type: 'button',
              className: 'danger',
              text: 'Decline',
              onClick: async () => {
                clearMessage();
                try {
                  await api('/api/setup/wallet/requests/resolve', {
                    method: 'POST',
                    body: JSON.stringify({ requestId: r.requestId, approve: false }),
                  });
                  showMessage('Declined ' + r.referenceCode);
                  await refresh();
                } catch (err) {
                  showMessage(err.message, true);
                }
              },
            }),
          ]),
        ]));

    cards.push(el('div', { className: 'card' }, [
      el('h2', { text: 'Neon Pay Wallet Console (No External Credentials Needed)' }),
      el('p', { text: 'Mint single-use gift vouchers, approve user top-up requests, or credit any signed-in Wallet ID directly.' }),
      el('div', { className: 'row', style: 'margin-bottom:12px' }, [mintPreset(1000), mintPreset(2000), mintPreset(2500), mintPreset(5000)]),
      voucherOutput,
      el('div', { className: 'field-row', style: 'margin:12px 0' }, [directAcctInput, directAmtInput, directCreditBtn]),
      el('h2', { style: 'margin-top:14px', text: 'Pending Top-Up Requests (' + pendingRequests.length + ')' }),
      ...reqRows,
    ]));

    for (const [groupName, items] of groups.entries()) {
      const children = [el('h2', { text: groupName })];
      for (const item of items) {
        const sourceText = item.source === 'vault'
          ? 'Saved in Vault'
          : item.source === 'file'
          ? 'Loaded from File'
          : item.source === 'env'
          ? 'Loaded from Env'
          : 'Not Set';
        const pillClass = 'pill ' + (item.source === 'none' ? '' : item.source);
        const input = el('input', {
          type: item.isSecret ? 'password' : 'text',
          autocomplete: 'off',
          placeholder: item.configured ? 'Configured (leave blank to keep current value)' : item.placeholder,
        });
        inputMap.set(item.key, input);

        const rowChildren = [input];
        if (item.source === 'vault') {
          rowChildren.push(el('button', {
            type: 'button',
            className: 'danger',
            text: 'Clear',
            onClick: async () => {
              clearMessage();
              try {
                await api('/api/setup/secrets', {
                  method: 'POST',
                  body: JSON.stringify({ updates: { [item.key]: null } }),
                });
                showMessage('Removed ' + item.key + ' from vault.');
                await refresh();
              } catch (err) {
                showMessage(err.message, true);
              }
            },
          }));
        }

        children.push(el('div', { className: 'field' }, [
          el('div', { className: 'field-head' }, [
            el('label', { text: item.label }),
            el('span', { className: pillClass, text: sourceText }),
          ]),
          el('div', { className: 'field-row' }, rowChildren),
        ]));
      }
      cards.push(el('div', { className: 'card' }, children));
    }

    const saveBtn = el('button', {
      type: 'button',
      text: 'Save & Apply Immediately',
      onClick: async () => {
        clearMessage();
        const updates = {};
        for (const [key, input] of inputMap.entries()) {
          if (input.value.trim()) updates[key] = input.value.trim();
        }
        if (Object.keys(updates).length === 0) {
          showMessage('Enter at least one value to save.', true);
          return;
        }
        try {
          const data = await api('/api/setup/secrets', {
            method: 'POST',
            body: JSON.stringify({ updates }),
          });
          for (const input of inputMap.values()) input.value = '';
          showMessage('Saved and activated: ' + data.updatedKeys.join(', '));
          await refresh();
        } catch (err) {
          showMessage(err.message, true);
        }
      },
    });

    const lockBtn = el('button', {
      type: 'button',
      className: 'secondary',
      text: 'Lock Vault',
      onClick: async () => {
        clearMessage();
        try {
          await api('/api/setup/lock', { method: 'POST', body: '{}' });
          sessionToken = '';
          showMessage('Vault locked and cleared from memory.');
          await refresh();
        } catch (err) {
          showMessage(err.message, true);
        }
      },
    });

    const signOutBtn = el('button', {
      type: 'button',
      className: 'secondary',
      text: 'Sign Out',
      onClick: () => {
        sessionToken = '';
        showMessage('Signed out of setup session (vault stays unlocked in server memory).');
        refresh();
      },
    });

    const actionsCard = el('div', { className: 'card' }, [
      el('div', { className: 'row' }, [saveBtn, lockBtn, signOutBtn]),
      el('p', { style: 'margin-top:12px;margin-bottom:0', text: 'Neon Pay works out of the box with zero external payment credentials. For unattended restarts of AI or flight keys, mount plain files in secrets/ or /run/secrets/.' }),
    ]);

    app.replaceChildren(actionsCard, ...cards);
  }

  async function refresh() {
    try {
      const status = await api('/api/setup/status', { method: 'GET' });
      lastStatus = status;
      updateBadge(status.vaultState);
      if (status.vaultState === 'unclaimed') {
        renderClaimView();
      } else if (status.vaultState === 'locked') {
        renderUnlockView();
      } else if (status.vaultState === 'unlocked' && sessionToken) {
        renderEditorView(status);
      } else if (status.vaultState === 'unlocked' && !sessionToken) {
        renderUnlockView();
      } else if (status.vaultState === 'env_managed') {
        renderEnvManagedSignIn();
      } else {
        app.replaceChildren(el('div', { className: 'card' }, [
          el('h2', { text: 'Local Vault Disabled' }),
          el('p', { text: 'Configure mounted secret files in secrets/ or /run/secrets/, or enable the vault directory.' }),
        ]));
      }
    } catch (err) {
      showMessage(err.message, true);
    }
  }

  refresh();
})();
</script>
</body>
</html>`;
  return { html, nonce };
}
