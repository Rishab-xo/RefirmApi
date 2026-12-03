# Refirm Frontend

Next.js frontend for Refirm — AI legal research, drafting and courtroom argument preparation.
It talks to the Spring Boot API in the root of this repository.

## Stack

- **Next.js 16** (App Router, Turbopack) · **React 19** · **TypeScript** (strict)
- **Clerk** for authentication
- Plain CSS (ported from the original React app) in `src/styles/`
- **Vitest** for unit tests, **ESLint** (incl. full jsx-a11y) and **Prettier**

## Getting started

Requirements: Node.js 20.9+ (24 recommended) and the backend running on `http://localhost:8080`.

```bash
cd frontend
cp .env.example .env.local   # then fill in the values
npm install
npm run dev                  # http://localhost:3000
```

### Environment variables

| Variable                            | Where       | Description                                                                                   |
| ----------------------------------- | ----------- | --------------------------------------------------------------------------------------------- |
| `NEXT_PUBLIC_CLERK_PUBLISHABLE_KEY` | browser     | Clerk publishable key (public by design).                                                     |
| `CLERK_SECRET_KEY`                  | server only | Clerk secret key. Never commit it or prefix it `NEXT_PUBLIC_`.                                |
| `NEXT_PUBLIC_API_BASE_URL`          | browser     | API base incl. version, e.g. `http://localhost:8080/api/v1.0`. Must be `https` in production. |

`.env.local` is git-ignored. Only `.env.example` is committed.

## Scripts

| Command             | What it does                                 |
| ------------------- | -------------------------------------------- |
| `npm run dev`       | Development server                           |
| `npm run build`     | Production build                             |
| `npm start`         | Serve the production build                   |
| `npm run check`     | Typecheck + lint + format check + unit tests |
| `npm run typecheck` | Generate route types and run `tsc`           |
| `npm run lint`      | ESLint                                       |
| `npm run format`    | Prettier (write)                             |
| `npm test`          | Vitest                                       |

## Project structure

```
src/
  app/            Routes (App Router). /workspaces is protected; its UI lives in layout.tsx
  components/     UI by area: layout, home, acts, judgments, intake, workspace/*, ui
  hooks/          useAsyncResource, useCopyToClipboard
  lib/
    api/          The only way to call the backend (auth, timeouts, safe errors)
    judgments/ workspaces/ drafting/ arguments/ intake/   Typed API calls + logic
  styles/         CSS per page/feature
  proxy.ts        Clerk session + strict nonce-based Content-Security-Policy
```

Backend types in `src/lib/**/types.ts` mirror the Java DTOs — keep them in sync when the API changes.

## Security notes

- Every API call goes through `src/lib/api/client.ts`: bearer token only to the API origin, no cookies,
  URL-encoded path params (`apiPath`), timeouts, and user-safe error messages (no server internals).
- Strict CSP with a per-request nonce (`src/proxy.ts`), plus `X-Frame-Options`, HSTS, `nosniff`,
  `Referrer-Policy` and `Permissions-Policy` (`next.config.ts`).
- Signed-in pages call `requireUser()` server-side; the API enforces auth independently.
- AI and user Markdown is rendered with `SafeMarkdown` (no raw HTML, sanitized, safe links).
- Confidential chat content is never written to browser storage.

## Deployment

1. Set the three environment variables above in the hosting provider (production Clerk keys, `https` API URL).
2. Add the frontend's production origin to the backend CORS allow-list (`SecurityConfig.java`).
3. `npm ci && npm run build && npm start` (or deploy to a Next.js host such as Vercel).
