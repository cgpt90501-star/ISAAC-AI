# ISAAC-AI Voice Ownership, Hands-Free Commands, and Safety Specification

Branch: `isaac-reliable-agent-dev-2026-12-09`

## Product intent

Give Message Reader, Home, and Living Room separate user-facing microphone controls and independent voice-session state. Preserve the existing Home and Living Room voice experience. Message Reader receives its own persistent, opt-in hands-free service.

## Android audio constraint

These are three independent feature controllers, not three simultaneous physical microphone streams. Android arbitrates microphone access and speech-recognition services may pre-empt one another. A single app-level audio coordinator must grant one active capture lease at a time, report which feature currently owns the microphone, release it on completion/error/stop, and allow priority hand-off. Do not silently start competing SpeechRecognizer instances.

Message Reader is the priority owner only when the user explicitly enables its Hands-Free Mode. When it is speaking TTS, recognition must pause to avoid hearing its own voice. Home and Living Room can retain independent enabled settings, but must announce when another feature currently owns the microphone and resume when the lease becomes available.

## Message Reader always-available mode

- Reuse and harden the existing `IsaacHandsFreeService`; do not create a duplicate listener.
- Require runtime RECORD_AUDIO permission and an explicit opt-in switch.
- Keep a visible ongoing foreground-service notification with a clear Stop action and accurate microphone status.
- Re-check permission and service state after process recreation; never silently re-enable after the user switches it off.
- Use bounded recognition retries and exponential backoff for repeated failures; avoid a tight restart loop.
- Release microphone and wake lock while disabled, during long network requests, and when the service is destroyed.
- Screen-off operation is best-effort under Android foreground-service, battery-management and OEM policies. A powered-off phone cannot listen.
- Internet questions while the display is off are supported only while the service is alive and the user has enabled microphone access. Screen pixels cannot be inspected while the display is off; use accessible notifications and recently observed state instead.

## Command catalog shown in Message Reader settings

### Messaging and app navigation
1. **WhatsApp** — “Open WhatsApp”; launch the installed WhatsApp app.
2. **Today's WhatsApp messages** — “Read my new WhatsApp messages from today”; read only messages exposed by notification previews or an approved accessibility session. Never claim access to hidden private chat history.
3. **Messages** — “Open Messages”; launch the installed default SMS app.
4. **Today's notifications** — “Read the new messages and notifications from today”; filter locally stored notification records by local date and identify the source app and sender.
5. **Explain a message** — “Explain that message”; summarize meaning, requested action and dates without inventing details.
6. **Reply** — “Reply to [person] saying [message]”; prepare the reply and require user confirmation before sending unless a narrowly scoped, explicit trusted automation policy is later configured.
7. **Ignore / keep quiet** — “Ignore it”, “Don't read this”, “Keep quiet”; cancel the current message flow without deleting the notification.
8. **Repeat** — “Repeat that”; repeat the last spoken answer.
9. **Stop reading** — “Stop reading”; stop TTS but keep the microphone listener available if Hands-Free Mode remains on.
10. **Stop listening** — “Turn off Message Reader microphone”; disable the persistent service and release resources.

### Phone awareness
11. **Phone status** — “What is happening on my phone?”; summarize available notifications, connectivity and battery information.
12. **Current notifications** — “Do I have any new notifications?”; report the notification listener's available records.
13. **Screen description** — “What is on my screen?”; only when screen is on and Android Accessibility or an explicitly authorized screenshot capture provides current evidence. If screen is off, say that current pixels are unavailable and offer notification context.

### Thinking and internet
14. **Ask a question** — “Isaac, answer this…”; send the question to the configured AI provider while the screen remains off if the service is active and network is available.
15. **Quick research** — “Look this up…”; retrieve web information and speak a concise result, with an audible indication when offline or unavailable.
16. **Remember a task** — “Remind me…”; create a local reminder only after confirming the interpreted date/time.

## Six emergency voice actions

Emergency actions must be discoverable in the command list, but sensitive actions require setup and confirmation:
1. **Emergency call** — “Prepare an emergency call”; show/speak the configured emergency number and require a clear confirmation before dialing.
2. **Call trusted contact** — “Call my emergency contact”; require the contact to be selected and verified in settings; confirm before calling.
3. **Send SOS location** — “Prepare an SOS location message”; obtain location permission, show the recipient and message, and confirm before sharing.
4. **Flashlight** — “Turn on the flashlight” / “Turn off the flashlight”; use camera permission only as required and report hardware limitations.
5. **Loud alarm** — “Sound the emergency alarm” / “Stop the alarm”; provide a visible cancel action and respect silent-mode/system restrictions.
6. **Emergency information** — “Read my emergency information”; read only details the user has deliberately entered and saved locally.

Do not auto-call, auto-share location, or send an SOS merely from an uncertain recognition result. Provide a spoken cancellation phrase and a visible cancel control.

## Five additional helpful voice capabilities

1. **Battery and data check** — report battery percentage, charging state and network availability.
2. **Find my phone** — sound the local alarm when the app is running and permissions allow.
3. **Quiet mode** — temporarily mute announcements without disabling the Message Reader service.
4. **Language switch** — allow English, Luganda, or mixed English/Luganda command handling when the installed recognition engine supports the selected language.
5. **Private mode** — pause reading message contents aloud and use short sender-only announcements until the user exits private mode.

## Privacy and safety boundaries

- Do not collect microphone audio when the relevant feature is disabled.
- Do not record or retain raw audio by default; process recognition results and discard audio buffers.
- Never expose password or editable login fields to screen-reading logic.
- Notification access only provides notification content exposed by the source app; it is not a universal WhatsApp chat database.
- Never send messages, place calls, or share location without the required user confirmation.
- Clearly distinguish current screen observations from notifications and previously observed information.

## Acceptance tests

1. Enabling Message Reader hands-free requests microphone permission and starts exactly one foreground listener.
2. Home and Living Room do not start competing capture while Message Reader owns the audio lease.
3. Disabling Message Reader immediately cancels recognition, releases wake lock, and removes its ongoing notification.
4. A screen-off test verifies service continuity where Android permits it; test after battery optimization and process recreation.
5. The service recovers from recognizer busy, network loss, no speech, and TTS errors without rapid restart loops.
6. Commands open WhatsApp and the default SMS app only when installed; otherwise give a clear spoken explanation.
7. “Today's messages” uses the device's local date and only accessible notification/message records.
8. Reply, emergency call, trusted-contact call and SOS location each require explicit confirmation.
9. Screen-off “what is on my screen?” never fabricates a current screenshot description.
10. Home, Living Room, message reading, trading and existing app navigation regression tests all pass.
11. Run unit tests, lint, instrumentation tests, and build the APK using the existing repository workflows only.

## Implementation sequence

1. Fix existing compile/lint blockers and add unit tests for the audio ownership coordinator.
2. Introduce the single audio lease manager and migrate each feature's microphone start/stop path without changing their UI behaviour.
3. Harden the existing Message Reader foreground service and its screen-off lifecycle.
4. Add the command catalog and implement navigation, notification reading, explain/repeat/quiet commands.
5. Add the five helpful capabilities and the six emergency actions with permission and confirmation gates.
6. Validate on Android emulator, then test on the user's Galaxy A10s. Emulator success is not a substitute for physical-device screen-off and battery-policy testing.
