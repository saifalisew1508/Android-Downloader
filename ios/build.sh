#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
VERSION=$(awk -F'"' '/versionName =/{print $2;exit}' ../app/build.gradle.kts)
BUILD=$(awk '/versionCode =/{print $3;exit}' ../app/build.gradle.kts)
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$BUILD" =~ ^[0-9]+$ ]]
mkdir -p dist
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for sdk in iphoneos iphonesimulator; do
    if [[ $sdk == iphoneos ]]; then
        target=arm64-apple-ios16.0
        dir="$tmp/device/Payload"
        platform=iPhoneOS
    else
        target=arm64-apple-ios16.0-simulator
        dir="$tmp/simulator"
        platform=iPhoneSimulator
    fi
    app="$dir/Velox.app"
    mkdir -p "$app"
    xcrun --sdk "$sdk" swiftc -parse-as-library -target "$target" -sdk "$(xcrun --sdk "$sdk" --show-sdk-path)" -swift-version 5 -O -module-name VeloxBrowser Velox.swift -o "$app/Velox"
    sips -s format png -z 120 120 ../app/src/main/res/drawable-nodpi/velox.webp --out "$app/Icon@2x.png"
    sips -s format png -z 180 180 ../app/src/main/res/drawable-nodpi/velox.webp --out "$app/Icon@3x.png"
    cat > "$app/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleExecutable</key><string>Velox</string>
<key>CFBundleIdentifier</key><string>com.saif.downloader</string>
<key>CFBundleName</key><string>Velox</string>
<key>CFBundleDisplayName</key><string>Velox</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>$VERSION</string>
<key>CFBundleVersion</key><string>$BUILD</string>
<key>CFBundleSupportedPlatforms</key><array><string>$platform</string></array>
<key>CFBundleIconFiles</key><array><string>Icon</string></array>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
<key>MinimumOSVersion</key><string>16.0</string>
<key>LSRequiresIPhoneOS</key><true/>
<key>UILaunchScreen</key><dict/>
<key>UIFileSharingEnabled</key><true/>
<key>LSSupportsOpeningDocumentsInPlace</key><true/>
<key>NSAppTransportSecurity</key><dict><key>NSAllowsArbitraryLoadsInWebContent</key><true/></dict>
<key>NSCameraUsageDescription</key><string>Allow a website to use the camera when you request it.</string>
<key>NSMicrophoneUsageDescription</key><string>Allow a website to use the microphone when you request it.</string>
<key>NSPhotoLibraryUsageDescription</key><string>Choose photos to share with a website.</string>
</dict></plist>
PLIST
    plutil -lint "$app/Info.plist"
    xcrun vtool -show-build "$app/Velox"
    if [[ $sdk == iphoneos ]]; then
        (cd "$tmp/device" && zip -qr "$tmp/unsigned.ipa" Payload)
        mv "$tmp/unsigned.ipa" "dist/Velox-$VERSION-ios-unsigned.ipa"
    else
        codesign --force --sign - "$app"
        codesign --verify --strict "$app"
        ditto -c -k --keepParent "$app" "dist/Velox-$VERSION-ios-simulator-arm64.zip"
    fi
done
for asset in dist/*; do unzip -tq "$asset"; done
