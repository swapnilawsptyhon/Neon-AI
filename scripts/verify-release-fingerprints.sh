#!/usr/bin/env bash
set -euo pipefail

# Verifies that the Android release keystore SHA-1 and SHA-256 certificate fingerprints
# match the entries registered in app/google-services.json without printing secrets.
#
# Required env vars:
#   RELEASE_KEYSTORE_PATH      Path to release .jks / .keystore file
#   RELEASE_STORE_PASSWORD     Keystore password (never printed)
#   RELEASE_KEY_ALIAS          Key alias inside the keystore
#
# Optional env vars:
#   GOOGLE_SERVICES_JSON       Defaults to app/google-services.json
#   RELEASE_KEY_PASSWORD       Defaults to RELEASE_STORE_PASSWORD

GOOGLE_SERVICES_JSON="${GOOGLE_SERVICES_JSON:-app/google-services.json}"

if [[ -z "${RELEASE_KEYSTORE_PATH:-}" || -z "${RELEASE_STORE_PASSWORD:-}" || -z "${RELEASE_KEY_ALIAS:-}" ]]; then
  echo "ERROR: RELEASE_KEYSTORE_PATH, RELEASE_STORE_PASSWORD, and RELEASE_KEY_ALIAS must be set." >&2
  exit 2
fi

if [[ ! -f "${RELEASE_KEYSTORE_PATH}" ]]; then
  echo "ERROR: Keystore file not found: ${RELEASE_KEYSTORE_PATH}" >&2
  exit 2
fi

if [[ ! -f "${GOOGLE_SERVICES_JSON}" ]]; then
  echo "ERROR: google-services.json not found: ${GOOGLE_SERVICES_JSON}" >&2
  exit 2
fi

KEYTOOL_OUT="$(keytool -list -v \
  -keystore "${RELEASE_KEYSTORE_PATH}" \
  -storepass "${RELEASE_STORE_PASSWORD}" \
  -alias "${RELEASE_KEY_ALIAS}" 2>/dev/null || true)"

if [[ -z "${KEYTOOL_OUT}" ]]; then
  echo "ERROR: Failed to read keystore metadata via keytool." >&2
  exit 1
fi

extract_fp() {
  local label="$1"
  echo "${KEYTOOL_OUT}" \
    | grep -E "^[[:space:]]*${label}:" \
    | head -n 1 \
    | sed -E "s/^[[:space:]]*${label}:[[:space:]]*//" \
    | tr -d ':' \
    | tr '[:upper:]' '[:lower:]'
}

SHA1="$(extract_fp 'SHA1')"
SHA256="$(extract_fp 'SHA256')"

if [[ -z "${SHA1}" || -z "${SHA256}" ]]; then
  echo "ERROR: Could not extract SHA1/SHA256 fingerprints from keystore." >&2
  exit 1
fi

node -e '
  const fs = require("node:fs");
  const [gsPath, sha1, sha256] = process.argv.slice(1);
  const data = JSON.parse(fs.readFileSync(gsPath, "utf8"));
  const clients = Array.isArray(data.client) ? data.client : [];
  const registeredHashes = new Set();
  for (const client of clients) {
    for (const oauth of client.oauth_client || []) {
      const h = String(oauth?.android_info?.certificate_hash || "").replace(/:/g, "").toLowerCase();
      if (h) registeredHashes.add(h);
    }
  }
  const sha1Ok = registeredHashes.has(sha1);
  const sha256Ok = registeredHashes.has(sha256);
  console.log(JSON.stringify({
    googleServicesPath: gsPath,
    registeredHashCount: registeredHashes.size,
    sha1Prefix: sha1.slice(0, 8) + "...",
    sha1MatchedInOAuth: sha1Ok,
    sha256Prefix: sha256.slice(0, 8) + "...",
    sha256MatchedInOAuth: sha256Ok,
    note: "Firebase App Check Play Integrity / Google Sign-In require SHA-1 (OAuth) and SHA-256 (App Check / App Links) in Firebase Console."
  }, null, 2));
  if (!sha1Ok) {
    console.error("ERROR: Release SHA-1 is not registered in google-services.json oauth_client entries.");
    process.exit(1);
  }
' "${GOOGLE_SERVICES_JSON}" "${SHA1}" "${SHA256}"
