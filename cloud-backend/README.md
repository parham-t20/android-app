# TELEFLOW Encrypted Cloud Relay Worker

Android OS cannot execute local code while a device is completely powered off. This independent Node.js worker executes TELEFLOW schedules and inline keyboard rules via Telegram MTProto (`telegram` / GramJS) while your phone is offline or turned off.

## Security
- Bearer token authentication (`TELEFLOW_RELAY_TOKEN`)
- Client-side **AES-256-GCM + PBKDF2** payload encryption before upload from Android (`CloudBackendClient.kt`)
- Place this service behind HTTPS (Caddy, Nginx, Cloudflare Tunnel, Railway, or Fly.io)

## Quick Start
```bash
cd cloud-backend
cp .env.example .env
# Set TELEFLOW_RELAY_TOKEN and optional TELEGRAM_STRING_SESSION_SLOT_1
npm install
npm start
```

Configure the HTTPS URL and Bearer token inside **TELEFLOW -> Settings -> Cloud Power-Off Relay Backend**.
