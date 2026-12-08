# ISAAC Live Diagnostic Bridge and Self-Test Reporting

## Stage 1: secure AI diagnostic connection
- User-started, five-minute diagnostic session.
- Pairing code exchanged for a short-lived signed session token.
- OpenAI API key stays in a Cloudflare Worker secret, never in the APK.
- The original limited diagnostic endpoint sends only the diagnostic text the user approves.
- This connects ISAAC to an OpenAI API model, not to the running ChatGPT Android app or this exact conversation. API usage is billed separately from a ChatGPT subscription.

## Stage 2: actual-phone self-test lab
Say **“test yourself”** (or “run self test” / “test ISAAC”) or tap the 🧪 dock shortcut to open the new `ISAAC Self-Test Lab`. It runs bounded tests on the real Android phone:
- Opens Chrome and performs a harmless public Google search.
- Opens YouTube, tests its search control, focused text entry and search submission.
- Opens TikTok and tests reading and scrolling the visible feed.
- Invokes the Google app search activity with the same harmless educational query.
- Checks speech-recognizer and microphone-permission readiness without recording audio, and whether Android exposes an input-method keyboard window and split-screen divider/labelled close controls.
- Records outcomes, timestamps, device/app version and failure details in the app's private storage at `files/reports/ISAAC_TEST_FINDINGS.md`.
- The user can upload the report to the GitHub branch `isaac-test-findings` using the authenticated report endpoint.

The test runner is explicitly user-started. It is not an unattended background agent. It does not test every installed app automatically; the first safe allowlist is Chrome, YouTube, TikTok and Google. More apps can be added as separate safe test profiles.

### Safety boundaries
- It does not send messages, make calls, post, like, follow, share, purchase, pay, trade, delete files, or change account/security settings.
- It does not upload screenshots, microphone recordings, passwords, private messages, contacts, payment data or full screen dumps.
- Search queries are harmless public educational queries.
- Android's accessibility service must already be enabled by the user.
- Split-screen inspection only records system-exposed controls. It does not tap an unlabeled X or guess which pane a close control would affect. The user must manually arrange split-screen before that test.
- A click accepted by Android is not proof that playback completed. The report separates action acceptance from observed screen change.
- Some apps, keyboards and Android system controls expose incomplete accessibility information; such results are reported as NOT FOUND / NOT OBSERVED, not falsely marked as passed.

## Deploy the Cloudflare Worker
1. Deploy the Worker from `bridge/cloudflare-worker`.
2. Add these Worker secrets:
   - `OPENAI_API_KEY`: OpenAI API key for the optional AI diagnosis endpoint.
   - `ISAAC_PAIRING_CODE`: long random pairing code.
   - `ISAAC_TOKEN_SECRET`: a different long random signing secret.
   - `GITHUB_TOKEN`: fine-grained GitHub token restricted to this repository with Contents read/write permission. Prefer restricting it to the `isaac-test-findings` branch.
3. Set these Worker variables:
   - `GITHUB_REPOSITORY=cgpt90501-star/ISAAC-AI`
   - `GITHUB_BRANCH=isaac-test-findings`
   - `OPENAI_MODEL=gpt-4.1-mini` (optional; the Worker default is `gpt-4.1-mini`).
4. Deploy and copy the HTTPS Worker URL into ISAAC Self-Test Lab.

Example:
```sh
npx wrangler secret put OPENAI_API_KEY
npx wrangler secret put ISAAC_PAIRING_CODE
npx wrangler secret put ISAAC_TOKEN_SECRET
npx wrangler secret put GITHUB_TOKEN
npx wrangler deploy
```

Never place any API or GitHub secret in source code, the APK, a report or a screenshot.

## Upload and inspect reports
1. Open the separate `ISAAC Self-Test Lab` launcher icon.
2. Enable ISAAC Accessibility Service in Android settings if it is not already enabled.
3. Enter the HTTPS Worker URL and pairing code.
4. Start the self-test while beside the phone; leave the phone undisturbed until it finishes.
5. Tap `SEND FINDINGS TO GITHUB`.
6. Inspect `reports/ISAAC_TEST_FINDINGS.md` on the `isaac-test-findings` branch.

The report branch is intentionally separate from application code. A report upload cannot modify app source files. Development fixes should be made on a separate reviewed branch, tested by CI, and merged only after review.

## Validation still required
A successful APK build does not prove the real-phone tests work on every app/device combination. Run unit tests, lint, emulator validation and then a real Samsung Galaxy A10s test. TikTok's package name may differ by region/version; if not installed under the expected package, it is marked skipped. The Android split-screen close menu varies by manufacturer and may not expose a stable accessibility label.

## Later stages
- Add more user-selected app profiles without granting unrestricted access to every installed app.
- Add screenshot-based visual observation only through Android's explicit MediaProjection consent and a visible active-session indicator.
- Add event-by-event action verification and safe recovery.
- Connect the report queue to a reviewed GitHub fix workflow. Never auto-merge or silently replace the installed APK.
