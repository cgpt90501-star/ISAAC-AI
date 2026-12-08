# ISAAC ChatGPT Live Diagnostic Bridge

## First-version capability
- Five-minute, user-started diagnostic session.
- Pairing code exchanged for a short-lived signed session token.
- OpenAI API key remains in a server-side Cloudflare Worker secret, never in the APK.
- Sends only a limited diagnostic report: app identity, Android version, accessibility-service status and connection errors.
- Displays the returned diagnosis and connection errors in ISAAC.
- Token expires automatically within five minutes.

## Important limitation
This first version is **not live screen sharing**. It does not send screenshots, read other apps' contents, listen to the microphone or execute phone actions. It proves the secure connection and diagnostic round trip without exposing private screen contents. Screen observation needs a separate explicit Android consent flow and is a later stage.

This connects ISAAC to an OpenAI API model, not to the running ChatGPT Android app or this exact chat session. API usage is billed separately from ChatGPT subscriptions. Official references:
- https://developers.openai.com/api/docs/quickstart
- https://developers.openai.com/api/reference/resources/responses/methods/create

## Deploy (one-time setup)
1. Create a Cloudflare account and deploy the Worker in bridge/cloudflare-worker.
2. Configure Worker secrets:
   - OPENAI_API_KEY: an OpenAI API key.
   - ISAAC_PAIRING_CODE: a long random pairing code (at least 8 characters).
   - ISAAC_TOKEN_SECRET: a different long random signing secret.
3. Optionally set OPENAI_MODEL as a Worker variable. Default: gpt-6.2-astra.
4. Copy the deployed HTTPS Worker URL into ISAAC's ChatGPT Live Diagnostics dialog and enter the pairing code.

Example commands:
    npx wrangler secret put OPENAI_API_KEY
    npx wrangler secret put ISAAC_PAIRING_CODE
    npx wrangler secret put ISAAC_TOKEN_SECRET
    npx wrangler deploy

Never put secrets in GitHub source files or the APK. The end endpoint causes the client to discard its token; server verification accepts it only until its five-minute expiry.

## Test
1. Open ISAAC and tap the new chain-link dock item.
2. Enter the deployed HTTPS Worker URL and pairing code.
3. Read the sharing explanation and tick consent.
4. Tap CONNECT FOR 5 MINUTES.
5. Tap SEND DIAGNOSTIC REPORT and verify that a diagnosis appears.
6. Tap DISCONNECT NOW.
7. Try an incorrect pairing code; it must fail with an authentication error.
8. Wait for expiry; ISAAC must show that sharing stopped.

## Next stage
Only after this round trip passes should screen observation be added. It should use Android's system screen-capture consent, share only while the timer is active, mask sensitive fields where possible, and keep all phone actions behind ISAAC's existing approval/security layer.
