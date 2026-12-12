# FreeData Reader

Experimental Android reader for people with restricted connectivity. The current development build can select local chapter images, reorder them, and read vertically or page by page. It can save Facebook source URLs locally and includes an isolated, logged-out post preview experiment; the experiment does not discover all images or import chapters.

## Status

This is an early development project, not a release. Automatic page/group discovery, a multi-series library, chapter downloads and private-group integration are not implemented. Access to Facebook, Meta's media CDN, image quality, and carrier charges depend on the connection and must be tested. No credentials or cookies are requested. Use content you have permission to read and redistribute.

## Build

Android SDK 35 and JDK 17 are required. Run `./gradlew :app:testDebugUnitTest :app:assembleDebug`. The debug APK is not a signed release. No analytics or third-party source repositories are enabled.
