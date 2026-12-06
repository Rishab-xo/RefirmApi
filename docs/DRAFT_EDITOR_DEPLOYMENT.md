# Refirm Legal Draft Editor — Production Deployment Guide

This guide documents the production setup, security hardening, and operational checklist for the Refirm Legal Draft Editor (`frontend/src/features/draft-editor/`), Gotenberg 9 PDF rendering service, AI drafting command route, and optional real-time collaboration service.

---

## 1. Environment Variables (`frontend/.env.local` / Deployment Secrets)

| Variable | Scope | Required | Default / Example | Purpose |
| --- | --- | --- | --- | --- |
| `NEXT_PUBLIC_CLERK_PUBLISHABLE_KEY` | Public | Yes | `pk_live_...` | Clerk authentication frontend key |
| `CLERK_SECRET_KEY` | Server | Yes | `sk_live_...` | Clerk server auth protecting `/api/drafts/*` routes |
| `NEXT_PUBLIC_API_BASE_URL` | Public | Yes | `https://api.refirm.in/api/v1.0` | Refirm Spring Boot backend API base URL (`https://` in prod) |
| `GOTENBERG_URL` | Server | Optional | `http://localhost:3005` | Internal URL for Gotenberg 9 (`/api/drafts/export-pdf`). Falls back to browser print dialog when unreachable. |
| `OPENAI_API_KEY` | Server | Optional | `sk-...` | Primary OpenAI-compatible API key for `/api/drafts/ai-command` SSE streaming |
| `OPENAI_BASE_URL` | Server | Optional | `https://api.openai.com/v1` | Custom OpenAI-compatible base URL (OpenAI, LiteLLM, Azure proxy, etc.) |
| `OPENAI_MODEL` | Server | Optional | `gpt-4o-mini` | Model ID used with `OPENAI_API_KEY` |
| `AI_PROVIDER` | Server | Optional | `ollama` | Forces Ollama when set to `ollama` |
| `OLLAMA_BASE_URL` / `OLLAMA_MODEL` | Server | Optional | `http://localhost:11434` / `llama3.1` | Self-hosted Ollama fallback if configured |
| `OPENROUTER_API_KEY` / `OPENROUTER_MODEL` | Server | Optional | `openai/gpt-4o-mini` | OpenRouter fallback when `OPENAI_API_KEY` is unset |
| `GROQ_API_KEY` / `GROQ_DRAFT_MODEL` | Server | Optional | `openai/gpt-oss-120b` | Groq fallback when higher-priority providers are unset |
| `GEMINI_API_KEY` / `GEMINI_DRAFT_MODEL` | Server | Optional | `gemini-2.5-flash` | Google Gemini streaming fallback |
| `NEXT_PUBLIC_COLLAB_WS_URL` | Public | Optional | `wss://collab.refirm.in` | Enables Phase 7 Yjs + Hocuspocus v3 multiplayer sync when set. Leave unset for single-user editing. |

> Never expose `CLERK_SECRET_KEY` or LLM API keys with a `NEXT_PUBLIC_` prefix.

---

## 2. Gotenberg 9 (Indian Script Fonts & SSRF Hardening)

The root [`Dockerfile.gotenberg`](../Dockerfile.gotenberg) extends `gotenberg/gotenberg:9` with metric-compatible MS Office substitutes and Indian script typography (`fonts-liberation`, `fonts-crosextra-carlito`, `fonts-noto-core`, `fonts-noto-ui-core`, `fonts-lohit-deva`, `fonts-dejavu-core`) so **Times New Roman**, Devanagari, Kannada, and ₹ symbols render consistently in court PDFs.

[`docker-compose.gotenberg.yml`](../docker-compose.gotenberg.yml) enforces:
- `--chromium-allow-list=^file:///tmp/.*` (blocks local file reads / SSRF at the Chromium layer)
- `--chromium-ignore-certificate-errors=false`
- `--api-timeout=30s` and `mem_limit: 1g`
- Client + server `sanitizeHtml(..., { pdfStrict: true })` stripping scripts, event handlers, `@import` / CSS `url(...)`, and external `<img>` sources before Chromium renders the HTML.

### Start & Verify Locally or on VPS

```bash
docker compose -f docker-compose.gotenberg.yml up -d --build
curl -fsS http://localhost:3005/health
```

Expected response: HTTP `200` with `{"status":"up",...}`.

### Firewall Requirement for Port `3005`

Port `3005` MUST NOT be exposed publicly on the internet. Bind Gotenberg to loopback or a private Docker/VPC network, and firewall `3005/tcp` so only the Next.js server can reach `GOTENBERG_URL` (e.g., `http://127.0.0.1:3005` or `http://gotenberg:3000` inside a shared Docker network).

---

## 3. Optional Real-Time Collaboration (`Hocuspocus v3`)

Real-time collaboration is strictly opt-in via `NEXT_PUBLIC_COLLAB_WS_URL`:

```bash
docker compose -f docker-compose.collab.yml up -d
```

- Single-user editing and 1.5s local/API autosave remain the default when `NEXT_PUBLIC_COLLAB_WS_URL` is unset.
- In production, terminate TLS in front of Hocuspocus (`wss://collab.example.com`) rather than exposing plain `ws://` over port `1234`.

---

## 4. Low-Cost Single-VPS Production Architecture (Ubuntu + Caddy)

A small Ubuntu 24.04 VPS (4 vCPU / 8 GB RAM) comfortably runs the Next.js frontend, Refirm Spring Boot backend, Gotenberg 9, and optional Hocuspocus behind **Caddy** for automatic HTTPS:

```caddyfile
app.refirm.in {
    reverse_proxy 127.0.0.1:3000
}

api.refirm.in {
    reverse_proxy 127.0.0.1:8080
}

collab.refirm.in {
    reverse_proxy 127.0.0.1:1234
}
```

### Firewall (`ufw`)

```bash
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow 22/tcp
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw enable
```

Keep ports `3000`, `3005`, `8080`, `5432` (Postgres), and `1234` restricted to `127.0.0.1` or internal Docker networks.

---

## 5. Backups & Crash Recovery

- **Client Crash Recovery:** `LegalDraftEditor` writes recovery snapshots (`draftStorage.ts`) to `localStorage` and wraps the editor workbench in `EditorErrorBoundary` (Download Recovery JSON, Copy Plain Text, Reload Editor).
- **Version Checkpoints:** Manual/autosave checkpoints and inline comment threads stay synchronized with document metadata.
- **Database Backups:** Schedule daily compressed PostgreSQL dumps (`pg_dump --format=custom`) for the Refirm database and sync off-box object backups (`rclone` / S3-compatible bucket) before running migrations or container upgrades.
- **Gotenberg / Hocuspocus Volumes:** Back up `hocuspocus_data` SQLite state (`docker compose -f docker-compose.collab.yml cp ...`) only if `NEXT_PUBLIC_COLLAB_WS_URL` is enabled in production.
