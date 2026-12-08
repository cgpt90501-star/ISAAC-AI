# MUTEBI ISAAC AI — Privacy notice

Last updated: 8 December 2026

## Information the app processes
- Messages you type or dictate, and the conversation context needed to answer.
- Text extracted from files you explicitly select for analysis.
- Screen text accessed only after you enable the Android Accessibility Service and request screen-reading or phone-control features.
- Microphone audio processed by the speech-recognition service selected on your Android device. The app receives the recognised transcript.

## Online AI processing
When the secure AI backend is deployed and connected, the conversation messages you submit are sent over HTTPS to the MUTEBI ISAAC AI Firebase Function and forwarded to Groq to generate an answer. The Groq API key is stored server-side in Firebase Secret Manager and is not included in the APK. The backend does not intentionally store conversation contents.

## Phone permissions
- Microphone: voice input.
- Accessibility: read accessible screen labels and carry out actions you request.
- Internet/network: AI answers and web research.
- Notifications: task progress notifications while a user-requested task is running.

The app does not intentionally send screen contents unless you ask it to read or interact with the screen. Do not ask the app to read private information unless you are comfortable sharing it with the AI service.

## Local storage
Workspace preferences, recent chat messages and a paused task plan may be saved locally on your device so they can be restored after the app restarts. App backup is disabled.

## Your choices
You can avoid online AI processing by not sending a message to the AI service. You can disable microphone permission or the Accessibility Service in Android Settings at any time. You can clear the in-app chat history.

## Important
This is a project privacy notice, not a legal compliance certification. The owner should review it before public distribution and add a public contact address and a published privacy-policy URL.
