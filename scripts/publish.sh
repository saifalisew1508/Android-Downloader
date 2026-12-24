#!/usr/bin/env bash
set -euo pipefail
version=$(awk -F'"' '/versionName =/{print $2;exit}' app/build.gradle.kts)
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
tag=v$version
notes="releases/$version.md"
test -s "$notes"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
for abi in arm64-v8a armeabi-v7a x86_64; do
    cp "packages/android-downloader-$abi/app-debug.apk" "$out/Velox-$version-android-$abi-test.apk"
done
cp "packages/velox-windows/Velox-$version-windows-x64.zip" "$out/"
cp "packages/velox-windows/Velox-$version-windows-x64-setup.exe" "$out/"
aab=packages/play-release-unsigned/app-release.aab
# Keep the signing key confined to the release job. Never sign a debug build with it.
if [[ -n "${VELOX_KEYSTORE_B64:-}" ]]; then
    umask 077
    printf '%s' "$VELOX_KEYSTORE_B64" | base64 -d > "$out/upload.keystore"
    signer=$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1)
    for abi in arm64-v8a armeabi-v7a x86_64; do
        input="packages/standalone-release/app-$abi-release-unsigned.apk"
        target="$out/Velox-$version-android-$abi-test.apk"
        test -s "$input"
        rm -f "$target"
        "$signer" sign --ks "$out/upload.keystore" --ks-key-alias "$VELOX_KEY_ALIAS" --ks-pass env:VELOX_STORE_PASSWORD --key-pass env:VELOX_KEY_PASSWORD --v4-signing-enabled false --out "$target" "$input"
        "$signer" verify "$target"
    done
    rm -f "$out/upload.keystore"
fi
if [[ -n "${VELOX_KEYSTORE_B64:-}" ]]; then
    bash scripts/sign-play.sh "$aab" "$out/Velox-$version-play-signed.aab"
else
    cp "$aab" "$out/Velox-$version-play-unsigned.aab"
fi
(cd "$out"; sha256sum Velox-* > SHA256SUMS.txt)
cp "$notes" "$out/notes.md"
{
    printf '\n## Downloads • %s\n\n' "$tag"
    for asset in "$out"/Velox-* "$out"/SHA256SUMS.txt; do
        base=$(basename "$asset")
        printf -- '- [%s](%s/%s/releases/download/%s/%s)\n' "$base" "$GITHUB_SERVER_URL" "$GITHUB_REPOSITORY" "$tag" "$base"
    done
} >> "$out/notes.md"
if gh release view "$tag" --json isDraft,targetCommitish > "$out/status.json" 2>/dev/null; then
    if [[ $(jq -r .isDraft "$out/status.json") == false ]]; then
        echo "Published tag already exists. Leaving it unchanged."
        exit 0
    fi
    test "$(jq -r .targetCommitish "$out/status.json")" = "$GITHUB_SHA"
else
    gh release create "$tag" --draft --target "$GITHUB_SHA" --title "Velox $version • Android and Windows" --notes-file "$out/notes.md"
fi
gh release upload "$tag" "$out"/Velox-* "$out"/SHA256SUMS.txt --clobber
gh release edit "$tag" --draft=false --notes-file "$out/notes.md"
gh release view "$tag" --json url,assets --jq '.url, (.assets[] | [.name,.size,.url] | @tsv)'
