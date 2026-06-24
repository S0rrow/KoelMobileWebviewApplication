# Koel Mobile WebView Application

TypeScript + Capacitor wrapper for a self-hosted Koel instance.


## Overview

This application loads a self-hosted Koel server directly as the top-level page of an Android WebView.

The Koel URL is configured through `.env` and applied to the native project when Capacitor sync runs. The app does not use an iframe, so Koel's own player implementation remains intact.


## Requirements

- Node.js 20+
- Android Studio with Android SDK
- JDK 21
- Android device or emulator
- Tailscale connected on both the Android device and the Koel server when using a Tailnet-only URL


## Environment Configuration

Create a `.env` file in the project root.

```
KOEL_URL=http://example.tailscale.ts.net:8080/#/home
```

KOEL_URL is required. The Capacitor configuration fails if it is missing.

Change KOEL_URL value inside `.env.example` and rename it to `.env`, or create new `.env` file and add KOEL_URL variable inside.

Do not commit .env. Add it to .gitignore.


```
.env
.env.local
```

Use .env.example as a shareable template.

```env
KOEL_URL=http://example.tailscale.ts.net:8080/#/home
```


## Initial Setup

Install dependencies

```
npm install
```

Create android project only if `android/` directory does not exist.

```
npm run add:android
```

Build web assets and sync the capacitor config.

```
npm run build
npm run sync
```

Open android project in Android studio.

```
npm run android

```

After updating `KOEL_URL` variable in `.env` file, sync capacitor agian

```
npm run sync
```

Rebuild and reinstall the android application.


## Build and Install on USB-Debugging Device

Confirm that the device is detected using adb.

```
adb devices
```

Build and install the debug app directly

```
cd android
.\gradlew.bat installDebug
```

Launch the app manually, or run:

```
adb shell monkey -p dev.lored.koelwebview 1
```

To generate an APK without installing it:

```
cd android
.\gradlew.bat assembleDebug
```

The generated apk file will be located at `android/app/build/outputs/apk/debug/app-debug.apk`.

Install the apk manually through ADB:

```
adb install -r android\app\build\outputs\apk\debug\app-debug.apk
```

## Android HTTP Notes

The current Koel endpoint uses plain HTTP, where Android 9 or later block cleartext traffic by default. Thus `capacitor.config.ts` enables cleartext traffic when `KOEL_URL` starts with `http://`.

For production or access without Tailscale or other security measures, HTTPS is preferable.

If the Koel server URL changes to HTTPS, update `.env` and run

```
npm run sync
```

## Media Streaming Notes

- The wrapper loads Koel as the top-level WebView page, not inside an iframe.
- `allowMixedContent` is enabled for compatibility with mixed HTTP media URLs.
- Keep Tailscale connected before opening the application.
- Android WebView debugging is enabled through `webContentsDebuggingEnabled`.
- If playback works in mobile Chrome but not in the application, inspect the WebView through Chrome remote debugging or Android Studio Logcat.

