#!/usr/bin/env bash
# Run locally on a trusted Linux/WSL machine, never on a hosted runner.
set +x
set -euo pipefail
umask 077
repo=saifalisew1508/Velox
dir="$HOME/.velox-signing"
key="$dir/velox.p12"
[[ -z "${CI:-}" && -t 0 ]] || { echo "Use a local terminal."; exit 1; }
for program in gh keytool sha256sum base64; do command -v "$program" >/dev/null; done
names=$(gh api --paginate "repos/$repo/actions/secrets" --jq ".secrets[].name")
vars=$(gh api --paginate "repos/$repo/actions/variables" --jq ".variables[].name")
if grep -Eq '^VELOX_(KEYSTORE_B64|KEY_ALIAS|STORE_PASSWORD|KEY_PASSWORD|CERT_SHA256)$' <<< "$names
$vars"; then
    echo "Existing signing settings detected. Review them before proceeding."
    exit 1
fi
if [[ ! -f "$key" ]]; then
    echo "A new key starts a new install chain. Stop if you already have a release key."
    read -rp "Type NEW to generate a permanent Velox key for $repo: " answer
    [[ "$answer" == NEW ]]
    mkdir -p "$dir"
    keytool -genkeypair -keystore "$key" -storetype PKCS12 -alias velox -keyalg RSA \
        -keysize 3072 -validity 12000 -dname 'CN=Velox Release'
fi
echo "Back up $key offline and save the password separately before continuing."
read -rsp 'Enter the keystore password to configure GitHub Actions: ' password
echo
[[ -n "$password" ]]
digest=$(VELOX_PASS="$password" keytool -exportcert -alias velox -keystore "$key" \
    -storepass:env VELOX_PASS | sha256sum | cut -d' ' -f1)
echo "Certificate SHA-256 $digest"
read -rp "Type UPLOAD to store the signing credentials as Actions secrets in $repo: " answer
[[ "$answer" == UPLOAD ]]
gh variable set VELOX_CERT_SHA256 --repo "$repo" --body "$digest"
printf velox | gh secret set VELOX_KEY_ALIAS --repo "$repo"
printf '%s' "$password" | gh secret set VELOX_STORE_PASSWORD --repo "$repo"
printf '%s' "$password" | gh secret set VELOX_KEY_PASSWORD --repo "$repo"
unset password
base64 -w0 "$key" | gh secret set VELOX_KEYSTORE_B64 --repo "$repo"
echo "Signing configured for the next unpublished version."
