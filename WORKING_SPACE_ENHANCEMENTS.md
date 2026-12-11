# ISAAC-AI Working Space — Additive Enhancement Specification

**Status:** Design additions for the existing Working Space  
**Target branch:** `isaac-reliable-agent-dev-2026-12-09`  
**Scope:** Conversation Room, Science & Research Room, Creative Studio, and shared room intelligence

## 1. Non-negotiable preservation rules

This document extends the existing Working Space specification. It does not replace it.

- Keep the current ISAAC-AI application, existing three-room experience, navigation, room identities, and current workflows.
- Do not create a second app, duplicate room, replacement workflow, or parallel assistant brain.
- Add capabilities inside the existing room architecture and reuse existing project services wherever practical.
- Keep voice-first interaction. New controls should be contextual, compact, and optional rather than turning the rooms into button dashboards.
- Do not remove or silently change existing working features. Any necessary migration must preserve existing behaviour and settings.
- Do not claim a feature is live until it is implemented and verified on a build/device.

## 2. Shared Second Self intelligence improvements

### 2.1 Intent understanding and room routing
- Understand the user's desired outcome rather than requiring exact command phrases.
- Select the appropriate existing room for a task and explain the handoff briefly.
- Ask one concise clarification when a missing detail could materially change the result.
- Keep the active task context when moving between rooms, without carrying unrelated private content.

### 2.2 Action preview and permission
- Before consequential actions, show a concise preview of what will happen.
- Require explicit approval before sending messages, publishing, spending money, deleting, overwriting, or making external changes.
- Provide clear states: listening, understanding, preparing, waiting for approval, working, completed, paused, and failed.
- Make stop, cancel, undo, and retry behaviour clear wherever the underlying action supports it.

### 2.3 Continuity and recovery
- Offer a short optional session recap and a way to continue unfinished work.
- Save recoverable drafts and project state locally where practical.
- Recover gracefully after app closure or low-memory termination.
- Let the user inspect, correct, or clear saved project notes; never imply that temporary chat context is permanent memory.

### 2.4 Accessibility and low-resource operation
- Support concise voice responses, repeat, slower explanation, and interruption.
- Respect Android font scaling and touch-target accessibility.
- Use lightweight previews, lazy loading, bounded caches, and reduced-motion options.
- Degrade gracefully on lower-memory devices and when network access is unavailable.

## 3. Conversation Room additions

### 3.1 Adaptive conversation modes
Second Self should naturally adapt to the user's request as a companion, English tutor, practical coach, explainer, brainstorming partner, or entertainment companion. These are conversational behaviours, not separate rooms or mandatory tabs.

### 3.2 Learning loop
- Offer short practice sessions with one learning goal at a time.
- Correct English kindly and explain the reason with a natural example.
- Let the user retry a sentence and compare the improved version.
- Adapt difficulty based on demonstrated understanding, not assumptions.

### 3.3 Practical step-by-step guidance
- Break cooking, dressing, everyday learning, and other practical tasks into manageable steps.
- Show quantities, checklists, or visual examples when useful.
- Let the user say “repeat that”, “slow down”, “show me”, or “next step”.
- Clearly distinguish general guidance from information that needs professional advice.

### 3.4 Conversation continuity
- Offer an optional end-of-session recap: what was discussed, decisions made, and the next step.
- Allow the user to choose what becomes a saved project note.
- Keep sensitive or unrelated information out of room handoffs unless the user requests it.

## 4. Science & Research Room additions

### 4.1 Research brief
For substantial questions, build a compact brief containing:
- The exact question and scope.
- Relevant location or date range, when applicable.
- What evidence would answer the question.
- Any important assumptions or unresolved details.

### 4.2 Source verification panel
For each important source, make available:
- Publisher or organisation and source title.
- Author, publication/update date, and original link when available.
- Whether it is a primary source, review, news report, or other secondary source.
- What claim it supports and what it does not establish.

Do not describe a source as verified merely because it appears in search results. Prefer original documents and corroborate important claims with independent sources.

### 4.3 Evidence comparison
- Separate established facts, reasonable interpretations, disputed claims, and unknowns.
- Show meaningful disagreements between credible sources rather than hiding them.
- Explain why confidence is high, medium, or limited, with a short reason.
- Flag stale, incomplete, promotional, or weakly supported information.

### 4.4 Data and chart integrity
- Every factual chart must identify its source, units, date range, and relevant method.
- Never present placeholder or sample values as researched facts.
- Label illustrative diagrams and hypothetical examples clearly.
- When data is insufficient, say so instead of inventing values.

### 4.5 Research notebook and teaching
- Let the user save a research summary, source list, diagram description, and follow-up questions into a named note.
- Support concise summary, detailed explanation, step-by-step lesson, and compare/contrast presentation through natural language.
- Keep citations attached to the claims they support when exporting or sharing notes.

## 5. Creative Studio additions

### 5.1 Creative command plan
Before a complex edit, translate the user's request into a short plan: source media, intended changes, output format, and any uncertain details. Preview the plan and ask before destructive or external actions.

### 5.2 Stronger non-destructive editing
- Keep the original source untouched.
- Represent edits as reversible operations where practical.
- Add named edit-history entries and allow users to undo/redo individual steps.
- Make layer visibility, ordering, rename, lock, and deletion available as layer support is implemented.
- Preserve a recoverable project draft between sessions.

### 5.3 Composition assistance
- Add optional guides for common aspect ratios and safe areas for social posts, stories, thumbnails, and video.
- Offer alignment, spacing, and text-readability checks.
- Keep smart suggestions optional and never overwrite the user's composition automatically.

### 5.4 Export controls and quality check
Before export, show:
- Output type and dimensions.
- Quality setting and estimated file size when it can be calculated reliably.
- Whether audio, text, layers, and transparency will be preserved.
- Any unsupported effects or format limitations.

Run a final check for missing media, clipped text, unexpected blank frames, and invalid output settings where the relevant editor supports those checks.

### 5.5 Media workflow expansion
Develop the existing studio in stages:
- **Photo:** masks and selections, layer controls, alignment guides, more crop presets, and export settings.
- **Video:** a real timeline, trim/split/reorder, transitions, titles, subtitles, and frame-accurate preview.
- **Audio:** tracks, voiceover, fades, volume automation, and sync controls.
- **3D and pixel art:** project organisation, scene/layer controls, preview, and export.

Do not expose placeholder tools as if they already work. Each tool must have a working operation and a tested output before being marked available.

## 6. Cross-room workflows

- Research → Creative: turn a sourced research brief into a poster, diagram, presentation, or short video while preserving source links.
- Conversation → Research: turn a learning question into a structured research brief.
- Creative → Conversation: let Second Self explain an edit or teach the user how to reproduce it.
- Any room → Notebook: save a user-approved recap or artifact reference.
- Keep a visible, concise handoff summary so the user knows what information is being carried into the next room.

## 7. Credit, privacy, and cost protection

- No Spline, Tripo, paid generative asset service, or credit-consuming generation action without first explaining the exact service, action, and expected cost and receiving explicit approval.
- Prefer existing Android, Kotlin, Compose, and already-integrated project capabilities for local deterministic work.
- Do not add paid SDKs, subscriptions, hidden API charges, or new external dependencies without approval.
- Reuse existing AI/network integrations only where their current terms and limits are understood; do not imply that network AI calls are cost-free.
- Do not upload personal media or private research to an external service without clear user awareness and permission.

## 8. Implementation order

1. **Foundation:** action states, safe previews, task continuity, recovery, and low-memory behaviour.
2. **Research trust:** source metadata, evidence distinctions, citation retention, and chart provenance.
3. **Studio reliability:** named history, draft recovery, export controls, and output checks.
4. **Conversation usefulness:** adaptive teaching, practice loops, and optional recaps.
5. **Advanced media:** layers, video timeline, audio tracks, 3D, and pixel-art workflows.

Implement in small, reviewable changes within the existing branch. After each slice, run the relevant unit tests, lint, and the established Android build workflow where available. Verify the actual app behaviour; source code presence alone is not proof of completion.

## 9. Acceptance criteria

An enhancement is complete only when:
- Existing room navigation and established workflows still work.
- The new capability performs its stated action end-to-end.
- Errors, cancellation, and unsupported cases are handled honestly.
- Originals and user data remain protected.
- It works within the target device's practical memory and performance limits.
- Tests/build checks pass, and the feature has been verified in the app.

**Guiding principle:** make the existing three rooms more capable and dependable without changing the identity or workflow of ISAAC-AI.
