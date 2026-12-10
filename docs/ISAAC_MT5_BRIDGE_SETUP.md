# ISAAC MT5 DEMO Bridge — VPS Setup

**Important:** The bridge is read-only. It publishes EURUSD DEMO quotes, M15 candles and indicator context to ISAAC-AI. It does not place or modify orders.

## 1. Prepare the VPS
- Use the existing Windows VPS and its existing MT5 terminal.
- Install Python 3.11 or newer on the VPS.
- Keep the bridge listener bound to `127.0.0.1:8765`; expose it only through an HTTPS reverse proxy.
- Obtain a domain name and configure a valid TLS certificate for the VPS. Do not use plain HTTP on a public network.

## 2. Create two different random tokens
Run PowerShell:
```powershell
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$publishBytes = New-Object byte[] 48
$readBytes = New-Object byte[] 48
$rng.GetBytes($publishBytes)
$rng.GetBytes($readBytes)
$publish = [Convert]::ToBase64String($publishBytes)
$read = [Convert]::ToBase64String($readBytes)
$rng.Dispose()
$env:ISAAC_PUBLISH_TOKEN = $publish
$env:ISAAC_READ_TOKEN = $read
[Environment]::SetEnvironmentVariable('ISAAC_PUBLISH_TOKEN', $publish, 'User')
[Environment]::SetEnvironmentVariable('ISAAC_READ_TOKEN', $read, 'User')
```
Use the publish token only in the MT5 EA. Use the read token only in ISAAC-AI Trading Display settings. Do not share either token or place it in screenshots.

## 3. Start the bridge service
From the repository folder:
```powershell
$env:ISAAC_BIND_HOST = '127.0.0.1'
$env:ISAAC_PORT = '8765'
py .\bridge\mt5_bridge_server.py
```
The process must remain running. For unattended operation, install it as a managed Windows service using a trusted service wrapper and configure automatic restart.

## 4. HTTPS reverse proxy
Configure the existing reverse proxy (for example, Caddy) to forward your HTTPS hostname to `127.0.0.1:8765`. Keep `/health`, `/api/mt5/publish` and `/api/mt5/snapshot` on the same host. Require a valid TLS certificate. Do not expose port 8765 publicly.

## 5. Configure MT5 DEMO
1. Open the existing Exness DEMO account in MT5 on the VPS.
2. Open Tools → Options → Expert Advisors.
3. Add the exact HTTPS bridge hostname to the allowed WebRequest URLs.
4. Open the EURUSD chart (broker suffixes such as EURUSDm are accepted by the publisher).
5. Attach `mt5/ISAAC_MT5_DEMO_PUBLISHER.mq5` to the chart.
6. Set `BridgeUrl` to the HTTPS hostname and `PublishToken` to the publish token.
7. Confirm the EA log reports successful HTTP 202 publishing.

## 6. Configure ISAAC-AI
1. Open the new Trading Display by swiping right from the left edge of the Working Space.
2. Open Trading Display Settings.
3. Enter the HTTPS bridge hostname and the read-only token.
4. Save, then press START OBSERVING.
5. Confirm the MT5 chart area displays actual closed M15 candles, live bid/ask and changing observation lines.
6. Press STOP OBSERVING and confirm the foreground notification disappears.

## 7. Acceptance checks
- Wrong token returns HTTP 401.
- A LIVE account or non-EURUSD symbol is rejected.
- A stale snapshot is rejected.
- MT5 disconnect makes the bridge report no fresh snapshot and the app disables verified signals.
- The service shows an ongoing notification while monitoring.
- No order is opened, changed or closed by the publisher or Android display.

Do not claim the connection is complete until these checks have been performed on the actual VPS, MT5 DEMO terminal and Android phone.