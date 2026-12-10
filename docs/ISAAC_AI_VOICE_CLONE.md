# ISAAC-AI Voice Clone

## Verified voice

- Display name: ISAAC-AI – Isaac Voice
- Provider: HeyGen Voice
- Voice ID: 448fed10c01c4924a4cd0aca9d7db95b
- Mode: Instant voice clone
- Provider status: ACTIVE
- Verification date: 2026-12-10

The voice is active and can generate speech. The owner should listen to the test clip and confirm that the similarity is acceptable before this voice is selected as the app's default voice.

## Test audio

A short English test was generated with the cloned voice:

- Text: "Hello, this is Isaac. Welcome to ISAAC-AI. I am here to help you learn, create, explore new ideas, and make your everyday tasks easier. Tell me what you would like to do, and we will work through it together."
- Duration: 14.70 seconds
- Audio URL: https://resource2.heygen.ai/text_to_speech/270c5bd9274149608647c387f87de56a/448fed10c01c4924a4cd0aca9d7db95b/id=56381ef553814bf8a9a4186b4c81a349.wav

## Integration requirements

The voice ID alone is not sufficient for the Android app to request new speech. Runtime synthesis requires authorized access to the HeyGen Voice API.

- Do not put a HeyGen API key or other private credential in this repository or in Android BuildConfig.
- Use a secure backend/proxy with the HeyGen API key stored as a server-side secret.
- The Android app should send text to the authenticated backend and receive audio bytes or a short-lived playback URL.
- Keep the voice ID in server-side configuration or a non-secret app configuration value.
- Add playback, cancellation, audio-focus handling, and fallback Android TextToSpeech behaviour.
- Do not treat the one-off test WAV as the dynamic voice service; it is only a sample recording.

## Acceptance check

The user must listen to the sample and confirm that the cloned voice sounds sufficiently like their own voice before enabling it as the default ISAAC-AI voice.
