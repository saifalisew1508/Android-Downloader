# Android Downloader

A native Android all-in-one download manager in development.

## First milestone

- Download direct HTTP/HTTPS links, including videos, audio, images, documents and other files.
- Paste links or share text links from other Android apps.
- Background transfers, progress, system download notifications and persistent history.
- Filter by status or media type; retry failures, cancel active downloads, open completed files.
- Save to the public Downloads directory using Android DownloadManager.
- Material 3 UI, automatic light/dark mode.

This version does not extract media from web pages, bypass DRM, or support manual pause/resume or parallel segmented transfers. Use it only for files you are authorized to download.

## Build

Android Studio / Gradle 8.9, JDK 17, Android SDK 35. Minimum Android 10 (API 29).

Run `gradle :app:testDebugUnitTest :app:assembleDebug`. The APK is at `app/build/outputs/apk/debug/app-debug.apk`. The Android Build workflow runs the same tasks and uploads the debug APK.

## Next milestones

- User-configurable download destinations and transfer limits.
- Link source adapters for authorized media downloads.
- Resumable segmented transfer engine, browser integration and further media tools.
