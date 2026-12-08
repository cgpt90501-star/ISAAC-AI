# MUTEBI ISAAC AI / PROJECT SECOND SELF

Owner: Mutebi Isaac  
Android package: `com.mutebi.isaacai`

This is a native Android application built with Kotlin and Jetpack Compose. The black-and-gold interface and existing workspaces are intentionally retained.

## Current app capabilities

- In-app text chat and speech-to-text input with an editable transcript.
- Android text-to-speech responses.
- Accessibility-based screen text inspection and requested UI actions after the user enables the service in Android Settings.
- Multi-step task planning with pause/continue/stop controls.
- Persistent recent chat history and paused task plans stored locally.
- Foreground notification while a user-requested task is running.
- Web research fallback: if the online AI backend is unavailable, a question opens Google Search in the app's web workspace.
- Text extraction from TXT, CSV, JSON, XML, Markdown, PDF (OCR, first 12 pages), DOCX, XLSX, PPTX and common image files.
- Workspace preferences and the existing Living Room and Working Space.

The app does not have a live MT5 trading connection and does not place trades.

## Secure AI backend — required one-time setup

The Groq key is **not embedded in the APK**. It is read by the Firebase Cloud Function from Firebase Secret Manager.

The Android app calls the Firebase callable function `chat` in region `us-central1`. It signs in with Firebase Anonymous Authentication before calling the function.

To activate online AI answers:

1. In the Firebase project `mutebi-isaac-ai`, enable **Authentication → Sign-in method → Anonymous**.
2. Ensure the project is on the Firebase **Blaze** billing plan (Cloud Functions deployment requires billing).
3. Create a Google Cloud service account for deployment and grant the Firebase/Cloud Functions deployment permissions plus permission to manage Secret Manager secrets.
4. Add the complete service-account JSON as a GitHub Actions secret named `FIREBASE_SERVICE_ACCOUNT`.
5. Ensure the existing GitHub Actions secret `GROQ_KEY` contains the valid Groq API key.
6. In GitHub, open **Actions → Deploy ISAAC secure AI backend → Run workflow**.

The deployment workflow stores `GROQ_KEY` in Firebase Secret Manager and deploys only the callable `chat` function. The Android APK build itself does not need the Groq key.

Until the backend has been deployed and Anonymous Authentication enabled, ISAAC remains installable and its phone/workspace features continue to work; online AI questions use the Google Search fallback instead of exposing an API key.

The backend requires Firebase Authentication and limits request size, token count and concurrent instances. Its in-memory per-user rate limit is best-effort and is not a substitute for a persistent billing quota or App Check in a public production launch.

## Build and tests

Requirements: JDK 17 and Android SDK Platform 35.

Build:
```bash
gradle testDebugUnitTest lintDebug assembleDebug
```

APK:
`app/build/outputs/apk/debug/app-debug.apk`

GitHub Actions runs the Brain unit tests and Android lint before producing the debug APK.

## Accessibility and background-task notes

- Phone-control features require the user to enable **MUTEBI ISAAC AI** under Android Accessibility settings. The app cannot enable this permission silently.
- Accessibility reads exposed labels and text; it is not full screenshot/computer vision. Unlabelled controls and custom video interfaces may remain unreadable.
- Long tasks show a foreground notification while running. Their plan and progress are saved so an interrupted task can be resumed manually after reopening the app. A task is not silently resumed after a process restart.
- Direct single-click handling retains its existing behaviour as requested by the owner.

## Privacy

See [PRIVACY.md](PRIVACY.md). Chat history and paused task plans are stored locally. Online chat messages and selected document text are sent to the secure AI backend only when you ask ISAAC to process them. Screen contents are read only when you request screen-reading or phone-control features.

Before public distribution, publish the privacy notice at a stable URL and review Firebase billing, App Check, authentication and quota protections.
