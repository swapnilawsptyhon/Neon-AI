import path from 'node:path';
import readline from 'node:readline';
import { fileURLToPath } from 'node:url';
import { createSecretStore, SECRET_DEFINITIONS } from './secretStore.mjs';

const currentDir = path.dirname(fileURLToPath(import.meta.url));
const backendRoot = path.resolve(currentDir, '..');
const vaultDir = path.resolve(backendRoot, 'data');
const secretFileDirs = [path.resolve(backendRoot, 'secrets'), '/run/secrets'];

function promptText(question) {
  return new Promise((resolve) => {
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout });
    rl.question(question, (answer) => {
      rl.close();
      resolve(answer);
    });
  });
}

function promptHidden(question) {
  return new Promise((resolve) => {
    if (!process.stdin.isTTY) {
      promptText(question).then(resolve);
      return;
    }
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout, terminal: true });
    const origWrite = rl._writeToOutput.bind(rl);
    let muted = false;
    rl._writeToOutput = (str) => {
      if (muted) {
        if (str.includes('\n') || str.includes('\r')) origWrite(str);
        return;
      }
      origWrite(str);
    };
    process.stdout.write(question);
    muted = true;
    rl.question('', (answer) => {
      muted = false;
      rl.close();
      process.stdout.write('\n');
      resolve(answer);
    });
  });
}

async function main() {
  const store = createSecretStore({ vaultDir, secretFileDirs, baseEnv: process.env });
  const state = store.getVaultState();
  console.log(`\nNeon AI Non-Variable Secret Setup`);
  console.log(`Vault directory: ${vaultDir}`);
  console.log(`Current vault state: ${state}\n`);

  if (state === 'env_managed') {
    console.log('ADMIN_API_TOKEN is set in this environment, so local vault claiming is disabled.');
    console.log('You can still place secret files in backend/secrets/ (e.g. duffel_access_token).');
    return;
  }

  if (state === 'unclaimed') {
    const pass1 = await promptHidden('Create admin vault passphrase (min 10 chars): ');
    const pass2 = await promptHidden('Confirm passphrase: ');
    if (pass1 !== pass2) {
      console.error('Passphrases do not match.');
      process.exitCode = 1;
      return;
    }
    store.claimAdmin(pass1);
    console.log('\nEncrypted vault created at backend/data/secrets.enc.json (mode 0600).\n');
  } else if (state === 'locked') {
    const pass = await promptHidden('Enter existing vault passphrase: ');
    store.unlockVault(pass);
    console.log('\nVault unlocked.\n');
  }

  const updates = {};
  console.log('Press Enter on any prompt to keep its current value unchanged.\n');
  for (const def of SECRET_DEFINITIONS) {
    const existing = store.resolveEntry(def.key);
    const statusLabel = existing.value ? `[${existing.source}]` : '[not set]';
    const label = `${def.label} ${statusLabel}: `;
    const val = def.isSecret ? await promptHidden(label) : await promptText(label);
    if (val.trim()) updates[def.key] = val.trim();
  }

  if (Object.keys(updates).length > 0) {
    const result = store.updateSecrets(updates);
    console.log(`\nEncrypted and saved ${result.updatedKeys.length} key(s): ${result.updatedKeys.join(', ')}`);
  } else {
    console.log('\nNo changes made.');
  }
  store.lockVault();
  console.log('Vault locked cleanly.\n');
}

main().catch((err) => {
  console.error(err?.message || 'Setup failed.');
  process.exitCode = 1;
});
