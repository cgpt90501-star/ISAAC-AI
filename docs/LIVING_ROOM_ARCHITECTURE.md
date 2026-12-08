# Second Self — Three Living Rooms Architecture

The three spaces are integrated into the app's existing Living Room entry and navigation; this is a replacement of the old Living Room experience, not a second independent Living Room. The old unused LivingRoomScreen implementation has been removed. Brain, Hands, accessibility protection and the Working Space remain intact.

## Room 1 — Conversation Living Room
- Voice-first conversation, gentle spoken replies and a visible listening state.
- Human-presence layer: avatar breathing/presence animation now; future rigged 3D avatar with idle, listening, speaking, eye gaze, facial expressions, hand gestures, sitting, standing, waving, laughing and dancing animation states.
- Furniture and device states: sofa, television, lamps and fan. A visual state is not considered a real-world action unless a connected device/action confirms it.
- Conversation controls: mute, listen, interrupt/stop speech, return home, and room switching.
- Future additions: user-approved wake phrase, turn-taking, short-term conversation context, user-selectable voice/personality, captions toggle, quiet mode and accessibility controls.

## Room 2 — Research Living Room
- Large research-display layout with an embedded in-room Google results WebView, voice-first research entry point and small live speech-caption strip driven by partial recognition results.
- Results should support source links, dates, source quality, images, charts, summaries, comparison, follow-up questions and save-to-notes.
- The AI should distinguish verified facts from estimates and clearly report when a source is unavailable.
- Future additions: structured AI summaries of the displayed results, image-specific result layouts, source credibility/date badges, citations and side-by-side source comparison.

## Room 3 — Creative Editing Studio
- Photo-camera launch, a video-capture intent, and Android document/media picker entry points.
- Returned video URI is retained when the camera app supplies one; otherwise the user can select the saved recording from Files/Gallery.
- Media selection state and a preview/workbench layout.
- Future additions: in-app CameraX photo/video capture with result returned to the room, media thumbnail grid, trim/crop/rotate, exposure/colour, background removal, captions, audio, timeline, undo/redo, non-destructive edits, export quality and explicit save/share confirmation.
- Original files must remain untouched until the user approves an exported copy.

## Shared capabilities to build
- One shared assistant identity/brain with room-specific tools, not three unrelated assistants.
- Natural speech input/output, interruption and clear listening/speaking/working/error states.
- Explicit permissions for microphone, camera and selected files; use Android's Storage Access Framework / Photo Picker rather than broad storage access.
- Task confirmation for consequential actions, visible progress, cancellation and recovery from errors.
- Low-memory mode for the Galaxy A10s: one room renderer at a time, capped frame rate, limited simultaneous effects, pause animations when backgrounded, and a 2D fallback.
- Privacy indicators and a clear camera/microphone stop control.

## 3D implementation gate
The repository currently uses AGP 8.9.2, Kotlin 2.1.20, compileSdk 35 and Java 17. The current SceneView 4.79.0 release requires a newer toolchain (AGP 9.4+, Kotlin 2.3+, compileSdk 37 and Java 21). Do not add that version to this app without a deliberate toolchain upgrade. The user already has a saved stylized portrait that can serve as the identity reference for the avatar; it should be used as the source for the head/face texture rather than substituting an unrelated AI face. A single 2D portrait is not itself a rigged 3D head/body: it still needs a UV-matched head texture, a compatible rigged body model, facial blendshapes or equivalent expression controls, and animation clips. The 3D stage must be introduced with a SceneView release proven compatible with the selected toolchain, user-approved/owned GLB avatar and room assets, a device performance check, and a 2D fallback. This initial screen is a functional navigation and interaction foundation, not a completed 3D human avatar or full video editor.
