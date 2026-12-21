#!/usr/bin/env bash
# Uploads the permanent signing key to the repository secrets, so CI builds install over local ones.
# Reads signing/release.jks and keystore.properties (both stay out of git). Run from anywhere.
set -euo pipefail
cd "$(dirname "$0")/.."
repo="${1:-Konzumik/discord-rpc-android}"
prop() { grep "^$1=" keystore.properties | cut -d= -f2- | tr -d '\n'; }
base64 -w0 signing/release.jks | gh secret set SIGNING_KEYSTORE_B64 -R "$repo"
prop storePassword | gh secret set SIGNING_STORE_PASSWORD -R "$repo"
prop keyAlias      | gh secret set SIGNING_KEY_ALIAS -R "$repo"
prop keyPassword   | gh secret set SIGNING_KEY_PASSWORD -R "$repo"
gh secret list -R "$repo"
