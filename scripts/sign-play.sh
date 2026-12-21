#!/bin/bash
# Run locally with a private keystore, or on the protected main branch with secrets.
set -euo pipefail
umask 077
input=${1:?Specify unsigned bundle}
output=${2:?Specify output bundle}
test -f "$input"
test ! -e "$output"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
if [[ -n "${VELOX_KEYSTORE_B64:-}" ]]; then
    printf '%s' "$VELOX_KEYSTORE_B64" | base64 --decode > "$tmp/upload.keystore"
    jarsigner -keystore "$tmp/upload.keystore" -storepass:env VELOX_STORE_PASSWORD -keypass:env VELOX_KEY_PASSWORD -signedjar "$tmp/signed.aab" "$input" "${VELOX_KEY_ALIAS:?Missing key alias}"
else
    jarsigner -keystore "${3:?Specify keystore path}" -signedjar "$tmp/signed.aab" "$input" "${4:?Specify key alias}"
fi
jarsigner -J-Duser.language=en -verify "$tmp/signed.aab" | tee "$tmp/check"
grep -q 'jar verified' "$tmp/check"
cp "$tmp/signed.aab" "$output"
