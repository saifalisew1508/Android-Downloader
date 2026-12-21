# Velox Android publishing checklist

The app package is `com.saif.downloader`. Version 0.24.0 uses code 28, targets API 36 and supports Android 10 or later. Verify package ownership and confirm the highest version code in the intended Google Play Console account before uploading. Do not submit a debug APK, an unsigned bundle or a bundle signed with a temporary test certificate.

## Signing and testing

1. In Play Console, check App integrity and compare the registered upload certificate fingerprint with `keytool -list -v -keystore path/to/upload.jks -alias yourAlias`. If this is an existing listing, use its upload key or the formal reset process.
2. For local signing, download the unsigned AAB from the release. Verify SHA256SUMS.txt and run `bash scripts/sign-play.sh input.aab signed.aab path/to/upload.jks yourAlias` with a JDK installed. Enter the password at the prompt. Keep the private key and backup out of Git.
3. Optional automation for future versions uses GitHub Actions secrets named VELOX_KEYSTORE_B64 (base64 of the upload keystore), VELOX_KEY_ALIAS, VELOX_STORE_PASSWORD and VELOX_KEY_PASSWORD. Restrict changes to main and workflow files. Only the push-to-main release job receives these inputs. Missing keystore produces an explicitly unsigned AAB.
4. CI validates the AAB, checks native 64-bit ELF segment alignment and measures delivery size. Retain the release-mapping artifact for the matching version. Test the signed AAB via internal testing on 16 KB and 4 KB Android devices. Confirm tab previews, private mode, extension installation, downloads, network interruption, notifications, storage cleanup and large file limits. Review Play pre-launch results and any account-specific closed testing requirements.

## Console declarations

- Provide a verified developer contact and a publicly accessible privacy policy matching the shipping build. Review the in-app privacy policy entry before submission.
- Complete Data safety and content rating using actual service behavior. Audit search providers, site requests, favicons, add-on updates, media metadata and filter-list services. Disclose local history, saved downloads and deletion controls. Do not claim that private tabs hide activity from visited sites.
- Review the dataSync foreground service declaration for user-initiated downloads. Provide the requested demonstration, notification behavior and stopping controls. Review browser and third-party media download policies and document rights to any sample content.
- Review all third-party notices, GeckoView and FFmpeg distribution obligations, and add-on behavior. Submit only authorized content.
- Provide current phone screenshots, store icon, feature graphic and final support contact. Review ads, audience, geographic availability and app access. Use a staged rollout after testing.

## Suggested English listing

**Velox Browser**

Browse with visual tabs and manage your file downloads in one place.

Switch between web pages using visual previews, organize bookmarks and keep an eye on download progress. Open saved files in compatible apps and export a webpage as a PDF. Resume supported transfers when the server and saved file allow it. Only download content you have permission to save.

[App signing](https://developer.android.com/studio/publish/app-signing) · [Play review](https://support.google.com/googleplay/android-developer/answer/9859455) · [Page sizes](https://developer.android.com/guide/practices/page-sizes)
