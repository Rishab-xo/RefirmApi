# Refirm Frontend — UI/UX Audit & Fix Plan

**For:** the AI coding agent (Antigravity) that will implement the fixes.
**Scope:** `frontend/` only — visual design, spacing, consistency, responsiveness and user flow.
**Not in scope:** backend, API contracts, auth/security logic, business behaviour.

> How this audit was done: a measurement of every stylesheet (values below are counted, not
> guessed), a review of every page component and user flow, and a **screenshot pass in Chrome**
> (signed in, backend offline) at 1512px, ~800px and phone width (iPhone 16 emulation, 394px).
> Findings confirmed in the browser are listed in §3B (desktop/tablet) and §3C (phone).
> Before and after each fix, open the page in a browser and look at it (see §8).

---

## 0. Ground rules (read first)

1. **Do not modify anything outside `frontend/`.** The backend (Java, `pom.xml`, `docker-compose.yml`) is owned by another team.
2. **Do not change these files' behaviour:** `src/lib/api/**`, `src/lib/env.ts`, `src/proxy.ts`, `src/lib/requireUser.ts`, `next.config.ts`, `src/components/ui/SafeMarkdown.tsx`. They hold the API client, security headers, CSP and auth. Styling around them is fine.
3. **Styling stack is your choice.** Tailwind CSS or a component library (e.g. shadcn/ui, Radix) may be used. Whatever you choose, implement the design system in §2 with it (tokens → Tailwind theme / CSS variables), migrate consistently, and keep the result accessible. Constraints: everything must be bundled locally (the strict CSP blocks external CDNs, scripts, fonts and stylesheets — do not load anything from third-party URLs), keep `next/font` for fonts, and do not leave two parallel styling systems half-migrated at the end.
4. **Do not put data in `localStorage` / `sessionStorage`.** Case data must never be stored in the browser.
5. **Keep it accessible:** interactive things stay `<button>`/`<a>`, keep `aria-*` attributes, visible focus (`:focus-visible`), `prefers-reduced-motion` handling.
6. **After every change run** `npm run check` (typecheck + lint + format + tests) and `npm run build` from `frontend/`. Both must pass with zero warnings.
7. Work in the order of §7. Do one area at a time; don't mix a token refactor with layout redesigns in the same change.

---

## 1. Summary — what is wrong

The UI was ported from several separately designed screens, and it shows. There is **no shared design system**:

| Measure (all CSS files)            | Found                                                                                                                                                                          | Target                                  |
| ---------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | --------------------------------------- |
| Distinct `font-size` values        | **62** (mixed `px` and `rem`: 400 rem, 138 px)                                                                                                                                 | ~9                                      |
| Distinct `padding` values          | **147**                                                                                                                                                                        | from a 4px scale                        |
| Distinct `gap` values              | 16 (2,3,4,5,6,8,10,12,14,16,18,20…)                                                                                                                                            | 4/8/12/16/24/32                         |
| Distinct `border-radius` values    | **24** (3,4,6,8,10,12,14,16,18,20,50%,9999…)                                                                                                                                   | 4                                       |
| Distinct `box-shadow` values       | **69** (90 uses — almost every shadow is unique)                                                                                                                               | 4                                       |
| Distinct hex colours               | **153**, from **4 different grey palettes** (gray `#111827/#6b7280`, zinc `#18181b/#71717a`, slate `#0f172a/#64748b`, plus `#111111`)                                          | 1 neutral palette + 1 accent + semantic |
| Line-heights                       | 18 distinct                                                                                                                                                                    | 3                                       |
| Page `<h1>` sizes                  | from **1.25rem to 3.8rem**, weights 700 and 800 for the same role                                                                                                              | 3 levels                                |
| Primary (dark) buttons             | **~37 separate classes**, 5 different "blacks", radius 6px→9999px, padding 4px→14px                                                                                            | 1 button component, 3 sizes             |
| Page container max-widths          | 680, 900, 960, 980, 1060, 1100, 1240, 1280, 1360px                                                                                                                             | 3 widths                                |
| Responsive breakpoints             | 580, 640, 768, 860, 900, 980, 1024, 1200px — and **most files have none**                                                                                                      | 2–3                                     |
| Uses of the existing CSS variables | **34** in ~12,000 lines of CSS (tokens exist in `globals.css` but are ignored)                                                                                                 | everywhere                              |
| Icon sizes                         | 10, 11, 12, 13, 14, 15, 16, 17, 18, 20, 22, 24, 26, 28, 32, 54                                                                                                                 | 14/16/20/24                             |
| Loading-state patterns             | 6 different (`drawer-loading`, `studio-loading-state`, `case-file-loading-state`, skeletons, `workspace-empty-state`…)                                                         | 1                                       |
| Error-state patterns               | 6 different (`search-error-banner`, `related-error-box`, `drawer-error-box`, `delete-modal-error-banner` reused outside delete dialogs, `intake-error-card`, inline red text)  | 1                                       |
| Dialog / modal card styles         | 8 different (`modal-card-clean`, `delete-modal-card`, `doc-modal-card`, `ai-modal-container`, `catalog-modal-container`, `modal-content-section`, `modal-card`, drawer panels) | 1 dialog + 1 drawer                     |

**User-flow problems** (details in §3): the intake result does not carry into the workspace, several
navigation items lead to the same place or to dead ends, signed-out users hit an abrupt sign-in wall,
"Coming soon" controls clutter the main header, and the public site and the workspace feel like two
different products.

---

## 2. Design system to introduce (do this first)

Add these tokens to `src/app/globals.css` `:root` (replace the current partial set; keep the existing
token _names_ that are already referenced, e.g. `--font-main`, `--text-main`, `--text-muted`,
`--border-light`, `--bg-primary`, `--bg-card`, `--shadow-*`, `--focus-ring`, `--header-height`).

### 2.1 Tokens

```css
:root {
  /* Spacing — 4px scale. Use ONLY these for padding, margin, gap. */
  --space-1: 4px;
  --space-2: 8px;
  --space-3: 12px;
  --space-4: 16px;
  --space-5: 20px;
  --space-6: 24px;
  --space-8: 32px;
  --space-10: 40px;
  --space-12: 48px;
  --space-16: 64px;

  /* Type scale (rem). Use ONLY these font sizes. */
  --text-xs: 0.75rem; /* 12px — badges, meta */
  --text-sm: 0.8125rem; /* 13px — secondary text, buttons-sm */
  --text-base: 0.875rem; /* 14px — body in app screens */
  --text-md: 1rem; /* 16px — body on marketing pages, inputs */
  --text-lg: 1.125rem; /* 18px — card titles */
  --text-xl: 1.375rem; /* 22px — section titles / dialog titles */
  --text-2xl: 1.75rem; /* 28px — app page titles (h1 in workspace/judgments/acts) */
  --text-3xl: 2.5rem; /* 40px — marketing section headings */
  --text-4xl: 3.5rem; /* 56px — marketing hero only */
  --leading-tight: 1.2;
  --leading-normal: 1.5;
  --leading-relaxed: 1.7;
  --weight-regular: 400;
  --weight-medium: 500;
  --weight-semibold: 600;
  --weight-bold: 700;

  /* Radius */
  --radius-sm: 6px; /* inputs, small chips, menu items */
  --radius-md: 10px; /* buttons (non-pill), cards inside panels */
  --radius-lg: 16px; /* cards, dialogs, panels */
  --radius-full: 9999px; /* pills, avatar, icon buttons */

  /* Neutral palette — ONE family (Tailwind "gray"; it is already the most used). */
  --gray-50: #f9fafb;
  --gray-100: #f3f4f6;
  --gray-200: #e5e7eb;
  --gray-300: #d1d5db;
  --gray-400: #9ca3af;
  --gray-500: #6b7280;
  --gray-600: #4b5563;
  --gray-700: #374151;
  --gray-800: #1f2937;
  --gray-900: #111827;

  /* Brand / accent — indigo (already used for links, active states) */
  --accent-50: #eef2ff;
  --accent-100: #e0e7ff;
  --accent-500: #6366f1;
  --accent-600: #4f46e5;
  --accent-700: #4338ca;

  /* Semantic */
  --success-50: #ecfdf5;
  --success-700: #047857;
  --warning-50: #fffbeb;
  --warning-700: #b45309;
  --danger-50: #fef2f2;
  --danger-600: #dc2626;
  --danger-700: #b91c1c;

  /* Surfaces & text (map existing names onto the palette) */
  --bg-primary: var(--gray-50);
  --bg-card: #ffffff;
  --bg-secondary: var(--gray-100);
  --text-main: var(--gray-900);
  --text-muted: var(--gray-500);
  --text-light: var(--gray-400);
  --border-light: var(--gray-200);
  --border-subtle: var(--gray-100);

  /* Elevation — only these four shadows */
  --shadow-sm: 0 1px 2px rgba(17, 24, 39, 0.05);
  --shadow-md: 0 4px 12px rgba(17, 24, 39, 0.08);
  --shadow-lg: 0 12px 32px rgba(17, 24, 39, 0.1);
  --shadow-xl: 0 24px 48px rgba(17, 24, 39, 0.16); /* dialogs, drawers */

  /* Layout */
  --container-narrow: 760px; /* forms, intake, chat thread, reading */
  --container-default: 1120px; /* app pages: judgments, acts, documents, matter, workspace home */
  --container-wide: 1320px; /* marketing home, navbar, judgment reader */
  --header-height: 64px;
}
```

Breakpoints (CSS can't use variables in `@media`; use exactly these values everywhere):
`640px` (phone), `1024px` (tablet / small laptop). Remove 580, 768, 860, 900, 980, 1200.

Icon sizes: **14** (inside buttons/inline), **16** (default), **20** (section icons), **24** (empty/error state icons). Replace all others.

### 2.2 Shared component classes

Create `src/styles/components.css` (import it once in `src/app/layout.tsx` after `globals.css`) with:

- **Buttons** — `.btn` + variant + size, used for every button in the app:
  - variants: `.btn-primary` (gray-900 bg, white text), `.btn-secondary` (white bg, gray-200 border, gray-900 text), `.btn-ghost` (no border, gray-600 text, gray-100 hover bg), `.btn-danger` (danger-600 bg), `.btn-accent` (accent-600 bg — use sparingly, max one per screen).
  - sizes: `.btn-sm` (32px high, `--space-3` horizontal, `--text-sm`), `.btn-md` (40px, `--space-4`, `--text-base`) default, `.btn-lg` (48px, `--space-6`, `--text-md`, marketing CTAs only).
  - shape: `--radius-full` for all buttons (the product already leans to pills); icon-only buttons are circles `.btn-icon` (32/40px).
  - states: hover darkens one step, `:disabled` → `opacity:.5; cursor:not-allowed`, `:focus-visible` → `--focus-ring`.
- **Card** — `.card` (white, 1px `--border-light`, `--radius-lg`, `--shadow-sm`, padding `--space-6`), `.card-interactive` adds hover border `--gray-300` + `--shadow-md`.
- **Badge / pill** — `.badge` (+ `.badge-neutral|accent|success|warning|danger`), `--text-xs`, `--weight-semibold`, `2px 8px`, `--radius-full`.
- **Page header** — `.page-header` with `.page-eyebrow` (`--text-xs`, uppercase, `--gray-500`, letter-spacing .08em), `.page-title` (`--text-2xl`, `--weight-bold`, `--leading-tight`), `.page-subtitle` (`--text-base`, `--gray-500`, max-width 60ch). Margin below: `--space-8`.
- **State view** — ONE pattern for loading / empty / error: `.state-view` (centered column, gap `--space-3`, padding `--space-12 --space-6`), `.state-view-icon` (48px circle, `--gray-100` bg; `--danger-50` for errors), `.state-view-title` (`--text-lg`, semibold), `.state-view-text` (`--text-base`, muted, max-width 48ch), then optional actions. Inline (in-panel) variant `.state-view-compact` with smaller padding.
  Implement once as a React component `src/components/ui/StateView.tsx` (`kind: 'loading'|'empty'|'error'`, `title`, `text`, `action?`) and replace the 6 loading + 6 error + many empty patterns with it.
- **Dialog** — `.dialog-card` (white, `--radius-lg`, `--shadow-xl`), `.dialog-header` (padding `--space-6`, title `--text-xl` semibold, close icon button top-right), `.dialog-body` (padding `0 --space-6 --space-6`), `.dialog-footer` (right-aligned buttons, gap `--space-3`, top border). Replace all 8 modal styles. Keep `src/components/ui/Dialog.tsx` (native `<dialog>`) — only restyle.
- **Drawer** — `.drawer-panel` for right-side panels (authority drawer, inspector judgment drawer, statute drawer): one header/tabs/body structure.
- **Form fields** — `.field`, `.field-label` (`--text-sm`, semibold, `--gray-700`), `.input`, `.select`, `.textarea` (height 40px, `--radius-sm`... use `--radius-md` for textareas, border `--gray-200`, focus border `--accent-500` + `--focus-ring`), `.field-hint`, `.field-error`.
- **Tabs / segmented control** — one `.tabs` + `.tab` (`aria-selected` styling) for: judgments court/domain tabs, reader rail tabs, inspector pills, review insight tabs, drafting sidebar tabs, related-judgments sub-tabs. Today each has its own look.

**Acceptance for §2:** `grep -E "font-size:\s*[0-9]" src/styles` returns only token definitions; no hard-coded hex colours outside `globals.css`; no `box-shadow` values outside tokens; every `<button>` that is a primary/secondary action uses `.btn`.

---

## 3. User-flow issues (highest UX impact)

| #   | Problem                                                                                                                                                                                                                                                                                                                                                           | Where                                                                                                              | Fix                                                                                                                                                                                                                                                                                                                                                                                                                           |
| --- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| F1  | **Intake → Workspace loses the result.** After generating a brief, "Open in Legal Workspace" creates an _empty_ quick consult; the brief the user just got is not there. Feels broken.                                                                                                                                                                            | `src/components/intake/LegalBriefViewer.tsx:35-43`                                                                 | Rename the button to "Continue in Workspace". After creating the workspace, send the user's original narrative as the first prompt (call the existing `submitWorkspacePrompt` with the narrative, mode `AUTO`), then route to `?tab=chat`. Pass the narrative from `IntakeOrchestrator` to `LegalBriefViewer` as a prop. If that's not acceptable, at minimum show a toast/explanation and offer "Copy brief" before leaving. |
| F2  | **Signed-out users hit a hard wall.** Navbar "Open Workspace", "Arguments", Features menu items and many Home CTAs link to `/workspaces…`, which redirects to a bare Clerk sign-in page with no context.                                                                                                                                                          | `src/components/layout/Navbar.tsx:115,126` · `src/app/page.tsx` (CTAs) · `src/app/sign-in/[[...sign-in]]/page.tsx` | Make the sign-in page a proper page: left side short value statement ("Sign in to open your workspace"), right side Clerk `<SignIn/>`. Use the same layout for sign-up. When signed out, label workspace links "Sign in to start" (use Clerk `<Show when="signed-out">`).                                                                                                                                                     |
| F3  | **Two products in one.** Public pages use the marketing navbar; `/workspaces*` hides it and shows a different header/logo/sidebar. The sidebar's "Judgments" link drops the user out of the app shell into the marketing layout with no way back except the browser.                                                                                              | `src/components/layout/AppShell.tsx:9` · `src/components/workspace/WorkspaceSidebar.tsx:100`                       | Keep the split, but: (a) add a "← Back to workspace" link in the navbar when the user is signed in (use `<Show when="signed-in">`), (b) open Judgments from the workspace inside the workspace frame **or** clearly mark it as leaving ("Judgments ↗"). (c) Use the same logo component and wordmark in both headers.                                                                                                         |
| F4  | **Duplicate / dead-end navigation.** "Case tracking" (Soon) goes to the same Matter view as "Matters". Task cards "Review a document", "Make a scanned document searchable" and "Translate a legal document" all open the same Documents page; Translate is "Coming soon" there → dead end. "Track your case" also opens Matters where tracking is "Coming soon". | `src/components/workspace/WorkspaceSidebar.tsx:66` · `src/lib/workspaces/view.ts:88-118`                           | Remove "Case tracking" from the sidebar until it exists. Remove the "Translate" and "Track your case" task cards (or move them into one "Coming soon" row at the bottom, visually de-emphasised and non-clickable). Merge "Review a document" + "Make searchable" into one card "Upload & review a document". Keep the grid balanced (6 cards → 3×2).                                                                         |
| F5  | **"Coming soon" clutter in the main header.** Credits, Upgrade to Pro and Help are disabled buttons with "Soon" tags, taking prime space on every workspace screen.                                                                                                                                                                                               | `src/components/workspace/WorkspaceHeader.tsx:58-80`                                                               | Move them into the user menu area as a single subtle text link "Plans & credits — coming soon", or hide them. The header should contain: logo, (temporary-session banner when relevant), user avatar.                                                                                                                                                                                                                         |
| F6  | **Matters vs chats confusion.** The sidebar lists workspaces under "RECENT CHATS", but they are matters/consultations; clicking one opens the chat, while "Matters" opens a dashboard that needs a matter selected first ("Select or create a matter"). Users can't tell a quick consult from a matter.                                                           | `src/components/workspace/WorkspaceSidebar.tsx:248` · `WorkspaceApp.tsx` (sidebar items)                           | Rename the section to "Recent" and show a small type badge per item: "Matter" vs "Consult" (data: `mode` = `CASE_PROJECT`/`QUICK_CONSULT` from `WorkspaceSummaryItem`). Clicking a Matter opens its dashboard; clicking a Consult opens its chat. The "Matters" nav item should list matters (filter `mode === 'CASE_PROJECT'`) instead of an empty prompt.                                                                   |
| F7  | **No "where am I" in the workspace.** Studios (Documents, Drafting, Arguments) don't show which matter they belong to; switching matter happens in a small dropdown inside the prompt bar only.                                                                                                                                                                   | `src/components/workspace/*`                                                                                       | Add a slim context bar at the top of the main canvas: breadcrumb `Matter title › Studio name` with a matter switcher. Reuse it in every view.                                                                                                                                                                                                                                                                                 |
| F8  | **Studios require a matter but say so late.** Drafting shows an empty state only after navigation; Arguments silently creates a temporary consultation on the first message.                                                                                                                                                                                      | `WorkspaceApp.tsx` drafting/arguments cases · `ArgumentsStudio.tsx`                                                | Be consistent: every studio without a matter shows the same `StateView` "Choose a matter" with the matter list + "Create matter" (Arguments may additionally offer "Start without a matter").                                                                                                                                                                                                                                 |
| F9  | **Inconsistent "new" actions.** "+" in sidebar = new task (goes home), "New" in Arguments = new session, "New chat with matter", "Create new matter" inside a prompt dropdown, "Browse Templates".                                                                                                                                                                | various                                                                                                            | Define two global actions in the sidebar top: **New chat** and **New matter** (dialog). Studio-local "New …" buttons use the same `.btn-secondary btn-sm` with a `+` icon.                                                                                                                                                                                                                                                    |
| F10 | **Prompt mode is hidden and unexplained.** Auto/Draft/Research/Query/Review dropdown has no description; users don't know what changes.                                                                                                                                                                                                                           | `src/components/workspace/PromptControls.tsx`                                                                      | Show each mode with a one-line description in the menu; show the active mode as a pill inside the input.                                                                                                                                                                                                                                                                                                                      |
| F11 | **Disabled controls with no explanation.** Formatting toolbar in the draft editor (7 disabled icons), Search/Share, language selector — disabled with only a `title`.                                                                                                                                                                                             | `src/components/workspace/drafting/DraftEditor.tsx` · `PromptControls.tsx` (LanguageBadge)                         | Remove the disabled formatting toolbar entirely until editing exists. Remove Search/Share. Show language as plain text "English" (not a dropdown-looking button).                                                                                                                                                                                                                                                             |
| F12 | **Long AI operations give little feedback in the workspace.** Intake has a staged progress view; workspace prompts, AI block drafting, sheet generation and uploads only show a spinner or "Working…".                                                                                                                                                            | `ChatStudio.tsx`, `DraftEditor.tsx`, `ArgumentsStudio.tsx`, `DocumentsStudio.tsx`                                  | Use one `AiProgress` inline component (spinner + current step text + elapsed seconds, like `IntakeProgressIndicator` but compact). Disable the triggering button and show its own spinner.                                                                                                                                                                                                                                    |

---

## 3B. Confirmed in the browser (screenshot pass)

Widths: **1512px** (desktop) and **~800px** (small laptop / tablet). Backend was offline, so data screens
show their empty/error states — which is exactly what several findings are about.

| #   | Severity | What was seen                                                                                                                                                                                                                                                                                                                  | Cause / where                                                                                                                                                                                       | Fix                                                                                                                                                                                                                                                      |
| --- | -------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| V1  | **High** | Sign-in page says **"Sign in to Cloud Share"** — wrong product name. Clerk's dark gradient button doesn't match the app.                                                                                                                                                                                                       | The name comes from the Clerk **dashboard** application name (not code). Styling: `ClerkProvider` in `src/app/layout.tsx` has no `appearance`.                                                      | Rename the Clerk application to "Refirm" in the Clerk dashboard (tell the user; not a code change). Add `appearance` to `ClerkProvider` (see §4.14).                                                                                                     |
| V2  | **High** | With the backend unreachable, the workspace sidebar says **"No recent chats"** and Matters says **"Select or create a matter"** — users think their data is gone.                                                                                                                                                              | `src/components/workspace/WorkspaceApp.tsx` never reads `workspaceList.error` (only `.loading` at line ~532); `WorkspaceSidebar` has no error state. Same for the detail fetch on non-matter views. | Pass `error` + `reload` to the sidebar and render a compact `StateView kind="error"` ("Couldn't load your matters · Retry"). In views that need the list, show the error instead of the empty state.                                                     |
| V3  | **High** | At ~800px the navbar overflows: "Sign in" wraps to two lines and the page gets a **horizontal scrollbar** (`scrollWidth 813 > clientWidth 799`).                                                                                                                                                                               | `.navbar-action` / `.btn-signin-minimal` in `src/styles/Navbar.css` (no breakpoints).                                                                                                               | Hamburger menu ≤1024px; `white-space: nowrap` on nav buttons.                                                                                                                                                                                            |
| V4  | Medium   | Home hero at 1512px breaks as "The AI Legal Operating / **System** / for Modern Advocates." — orphan word.                                                                                                                                                                                                                     | `.hero-main-title` (`Home.css`) 3.8rem with no `max-width` in `ch`; forced `<br/>` in `src/app/page.tsx`.                                                                                           | Remove the `<br/>`, set `max-width: 18ch; margin-inline: auto; text-wrap: balance;` and use `--text-4xl`.                                                                                                                                                |
| V5  | Medium   | Home showcase sections: big unbalanced empty areas (short copy column next to tall mock card), very large gaps between sections.                                                                                                                                                                                               | `.showcase-layout` / `.showcase-section` in `Home.css`.                                                                                                                                             | Vertically centre the copy column (`align-items: center`), cap section padding at `--space-16`, keep mock cards ≤ 560px tall.                                                                                                                            |
| V6  | Medium   | Judgments at 1512px: page content left edge is ~110px right of the navbar logo; court tabs and domain pills **overflow with visible scrollbars even on desktop**; active court pill is **black** but active domain pill is **indigo**; count badge is purple.                                                                  | `.judgments-topic-container { max-width: 1060px }` vs navbar 1280px; `.court-tabs-bar`/`.domain-tabs-scroll { overflow-x: auto }` in `JudgmentsPage.css`.                                           | Align containers (§2.1 widths). Replace the courts row with a select/segmented control (only one court is active); let domain pills wrap (`flex-wrap: wrap`) on desktop and scroll only ≤640px with hidden scrollbar + fade edge. One active-pill style. |
| V7  | Medium   | Space between navbar and page content differs per page: Judgments ≈24px, Intake ≈48px, Acts ≈56px.                                                                                                                                                                                                                             | Each page sets its own top padding.                                                                                                                                                                 | All public app pages: `padding-top: var(--space-10)`; marketing hero its own.                                                                                                                                                                            |
| V8  | Medium   | Judgment reader error: an empty white "Judgment" title card above a large red box; Retry icon touches its label ("⟳Retry"). Library uses a compact banner for the same situation.                                                                                                                                              | `JudgmentReader.tsx` + `.drawer-error-box` / `.btn-modal-action-subtle` in `JudgmentsPage.css`.                                                                                                     | Hide the title card when there's no data; use `StateView kind="error"`; buttons with icons need `gap: var(--space-2)`.                                                                                                                                   |
| V9  | Medium   | Empty states differ per screen: Chat is vertically centred with a 1.6rem title; Matters/Drafting/Review sit at the top with ~1.1rem titles; Documents is plain left-aligned text. Every empty state uses a **briefcase** icon (wrong for Review/Documents). "Go to documents" has a **+** icon (it navigates, doesn't create). | `WorkspaceEmptyState` in `WorkspaceApp.tsx`, `ChatStudio.tsx`, `DocumentsStudio.tsx`.                                                                                                               | One `StateView` with a per-screen icon (FileText for documents/review, Scale for drafting, Gavel for arguments). Use `ArrowRight` for navigation actions, `Plus` only for create.                                                                        |
| V10 | Medium   | Arguments: domain/perspective selects are tiny grey text in the subtitle line (easy to miss); "Argument Sheet" button looks disabled; the message box is full width while Chat's dock is a centred 720px card. Empty-state icon is a dark square while others use a light circle.                                              | `ArgumentsStudio.tsx` (~line 242), `FreeArgumentsStudio.css`.                                                                                                                                       | Proper labelled settings row; normal `.btn-secondary` for "Argument sheet"; reuse the Chat dock width/style.                                                                                                                                             |
| V11 | Low      | Workspace home: task-card titles don't line up across a row (2-line titles push content); the main prompt bar is small/low-contrast (≈32px high, light grey).                                                                                                                                                                  | `.home-task-card`, `.home-central-input-bar` in `WorkspacePage.css`.                                                                                                                                | Cards: `display:flex; flex-direction:column; justify-content:flex-start; min-height` equal; prompt bar 48–56px, `--border-light` border + `--shadow-sm`, `--text-md`.                                                                                    |
| V12 | Low      | Mixed accents visible side by side: purple (chat suggestion titles, sidebar "+", "Ask Refirm" pill, "Upgrade to Pro" link, count badges), indigo (domain pill, links), black (primary buttons).                                                                                                                                | many files.                                                                                                                                                                                         | Use `--accent-*` (indigo) only; remove purple except as illustration in marketing mock cards.                                                                                                                                                            |
| V13 | Low      | Create-matter dialog: native `<select>` looks different from the text inputs (height, font, arrow).                                                                                                                                                                                                                            | `MatterFormDialog.tsx` inline style.                                                                                                                                                                | `.select` component class matching `.input`.                                                                                                                                                                                                             |
| V14 | Low      | Sidebar item says **"Templates"** but opens the drafting studio (with drafts, not just templates).                                                                                                                                                                                                                             | `WorkspaceSidebar.tsx` NAV.                                                                                                                                                                         | Rename to "Drafting".                                                                                                                                                                                                                                    |
| V15 | Low      | Workspace header shows "Credits SOON" and "Upgrade to Pro SOON" prominently on every screen (confirms F5).                                                                                                                                                                                                                     | `WorkspaceHeader.tsx`.                                                                                                                                                                              | See F5.                                                                                                                                                                                                                                                  |

---

## 3C. Phone width (iPhone 16 emulation, 394px) — confirmed

Measured with `document.documentElement.scrollWidth` vs `clientWidth` (394px):

| Page                             | Page width                                                                   | Overflowing element(s)                                                                                          |
| -------------------------------- | ---------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| `/`                              | **786px** (2× the screen)                                                    | `.navbar-links`, `.navbar-action`                                                                               |
| `/judgments`                     | 759px                                                                        | navbar; `.court-tab-card` row runs to 1805px and `.domain-pill-btn` row to 2433px (scrolling inside their rows) |
| `/acts`                          | 759px                                                                        | navbar                                                                                                          |
| `/intake`                        | 745px                                                                        | navbar                                                                                                          |
| `/sign-in`                       | 786px                                                                        | navbar                                                                                                          |
| `/workspaces?tab=free-arguments` | 394px, but the **sidebar keeps 260px** and the main canvas is **134px wide** | `.lawgic-sidebar` (fixed width, no breakpoint)                                                                  |

| #   | Severity     | What was seen                                                                                                                                                                                                                                                     | Fix                                                                                                                                                                                                                                                                                                                                                           |
| --- | ------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| P1  | **Critical** | **Every public page is twice the screen width on phones** because the navbar never collapses: links and buttons run off-screen, the browser zooms the whole page out, and "Acts / Arguments / Intake / Sign in" are unreachable.                                  | Mobile navbar at ≤1024px: logo + hamburger button; links, "Open Workspace" and Sign in/avatar move into a full-width drop-down panel (`aria-expanded`, closes on route change/Escape). `Navbar.tsx`, `Navbar.css`.                                                                                                                                            |
| P2  | **Critical** | **Workspace is unusable on phones**: sidebar takes 260px of 394px; studio content is squeezed into a 134px strip with words breaking mid-way; header "Upgrade to Pro" and the avatar are cut off.                                                                 | ≤640px: sidebar becomes an off-canvas drawer (hidden by default, opened from a menu button in `WorkspaceHeader`, overlay + Escape to close); main canvas full width. 641–1024px: default to the 56px collapsed rail. Header ≤640px: logo + menu button + avatar only. `WorkspaceApp.tsx`, `WorkspaceSidebar.tsx`, `WorkspaceHeader.tsx`, `WorkspacePage.css`. |
| P3  | High         | **"Loading workspace…" is unstyled** (plain text top-left) — at every width, on every workspace load.                                                                                                                                                             | `src/components/workspace/WorkspaceClient.tsx` uses class `drawer-loading`, which is defined in `JudgmentsPage.css` (not loaded on workspace routes). Use the shared `StateView kind="loading"` (full-height centred).                                                                                                                                        |
| P4  | Medium       | Judgments header on phone: the "35,415 Judgments" badge wraps beside a 2-line title; the meta line ("Supreme Court of India · 35,415 judgments available · Full-text reader available") breaks into three ragged columns; search placeholder is cut ("…section"). | ≤640px: badge below title; meta line as a wrapped list with `row-gap`; shorter placeholder ("Search judgments, sections, keywords").                                                                                                                                                                                                                          |
| P5  | Medium       | Intake on phone: outer page padding + card padding leave ~280px for content; the main button label wraps to two lines.                                                                                                                                            | ≤640px: card padding `--space-5`, page gutter `--space-4`; full-width button with a shorter label (see §6).                                                                                                                                                                                                                                                   |
| P6  | Low          | Horizontal filter rows on phones show a visible mini scrollbar under them.                                                                                                                                                                                        | Hide the scrollbar (`scrollbar-width: none`, `::-webkit-scrollbar{display:none}`) and add a right-edge fade to hint scrolling.                                                                                                                                                                                                                                |

---

## 4. Page-by-page issues

### 4.1 Global shell — `Navbar.tsx`, `Navbar.css`, `AppShell.tsx`

- Navbar has **no responsive styles**: 5 links + CTA + avatar overflow below ~900px. Add a hamburger menu at `≤1024px` (button with `aria-expanded`, slide-down panel).
- Navbar container is 1280px, global `.container` 1240px, Home sections other widths → edges don't line up while scrolling. Use `--container-wide` for navbar and marketing, `--container-default` for app pages.
- Active link style (gray-100 pill) differs from workspace sidebar active style and from tabs elsewhere. Align with the Tabs/nav pattern.
- Features dropdown opens on hover only visually; ensure click/keyboard parity (it does) and add a small description divider/padding using tokens.

### 4.2 Home — `src/app/page.tsx`, `Home.css` (1,238 lines)

- Hero title 3.8rem / 2.8rem (mobile) and section headings 2.6rem / 2.1rem — use `--text-4xl` / `--text-3xl`, and the mobile overrides at 640px.
- Section rhythm: vertical padding between showcase sections varies; set every `.showcase-section` to `padding: var(--space-16) 0` (`--space-12` on mobile).
- 10 inline `style={{…}}` attributes in `page.tsx` (e.g. `maxWidth: '100%'`, `marginTop: '12px'`, `borderRight`) — move to classes.
- Two CTA styles on the same page (`btn-hero-dark`/`btn-hero-light` and `btn-pill-primary`/`btn-pill-secondary`) → `.btn-primary btn-lg` / `.btn-secondary btn-lg` for hero & footer, `.btn-primary btn-md` in sections.
- Mock "replica" cards use many tiny font sizes (0.72–0.82rem) and their own shadows — fine to keep as illustrations, but restrict them to `--text-xs/sm` and `--shadow-lg`.
- Footer CTA copy: "Launch Two-Pass Intake" is internal jargon (see §6).
- Only one breakpoint (1024px). Check 375px width: replica cards with 3 panes will overflow — stack panes vertically at ≤640px or hide the side panes.

### 4.3 Judgments library — `JudgmentsLibrary.tsx`, `JudgmentsPage.css` (2,231 lines)

- Page title 2.2rem/800 vs other app pages 2.15–2.25rem/700 — use `.page-header`.
- Three stacked horizontal pill rows (courts → domains → topics) + issue pills = heavy, unclear hierarchy. Make courts a compact segmented control/select, keep domains as the main filter row, and show topics as a secondary row only when a domain is selected.
- 12 inline styles (empty state, high-court card) → classes / `StateView`.
- Result cards: badges row mixes colours (indigo cite, green "Cited by", gray tags) — use `.badge` variants consistently; card padding to `--space-6`; grid gap `--space-4`.
- Error banner vs empty state vs loading use 3 different looks → `StateView`.

### 4.4 Judgment reader — `JudgmentReader.tsx`

- Container 1360px vs library 1060px → jumping width when moving between them. Use `--container-wide` for both, or keep library default and reader wide but align left edges.
- Top bar: "Back", a badge, and two copy buttons with different styles (`drawer-back-btn` vs `btn-modal-action-subtle`) — use `.btn-ghost btn-sm` for all.
- Right rail tabs style differs from library pills — use shared Tabs.
- Below 1024px the 2-column grid should stack with the rail first collapsed into tabs (currently only partially handled at 860px).

### 4.5 Acts — `ActsBrowser.tsx`, `ActsPage.css`

- Search input styling differs from Judgments search input (height, radius, icon offset). Use one `.search-input` component class.
- "Jump to an act" pills and section cards use their own colours; align with `.badge`/`.card-interactive`.
- Section dialog uses `modal-content-section` (own style) → shared Dialog.
- Static count "1,05,066 Judgments" next to IPC title looks like live data — mark as approximate or remove.

### 4.6 Intake — `IntakeOrchestrator.tsx`, `IntakeProgressIndicator.tsx`, `LegalBriefViewer.tsx`, `IntakeWorkflow.css`

- Uses a different "black" (`#111111`) and button radii (40px/50px) than the rest of the app.
- Orange accent on the required asterisk (`#e65100`) and the assumptions card (yellow `#ffd43b` border 2px) introduce colours used nowhere else → use `--danger-600` for required marks and `--warning-*` tokens.
- Brief action bar has 4 buttons of equal weight → one primary ("Continue in Workspace"), others secondary/ghost.
- The brief "paper" (`brief-paper-container`, padding 48px, radius 20px) differs from the drafting paper (`doc-paper-sheet`) — they show the same kind of content; use one `.paper` style.
- No breakpoints at all: check 375px — textarea, footer and chips row.
- Sample-situation chips truncate at 60 chars with "…" mid-word; truncate with CSS (`text-overflow: ellipsis`) instead.

### 4.7 Workspace shell — `WorkspaceApp.tsx`, `WorkspaceHeader.tsx`, `WorkspaceSidebar.tsx`, `WorkspacePage.css` (1,664 lines, **0** CSS variables, **0** breakpoints)

- **Not usable on tablets/phones**: fixed 260px sidebar + canvas, no media queries. At ≤1024px collapse the sidebar to the existing 56px rail by default; at ≤640px make the sidebar an off-canvas drawer opened from a menu button in the header.
- Header: see F5. Temporary-session banner should be a full-width slim bar under the header (warning tokens), not squeezed in the centre.
- Sidebar items: title + subtitle sizes/colours differ from Matter dashboard list rows; unify list-row style (`.list-row`: 12px 16px padding, title `--text-base` semibold, meta `--text-xs` muted).
- Delete button on sidebar items is always visible → show on hover/focus-within only (keep it reachable by keyboard).
- Home (workspace): greeting 2.5rem vs other titles; prompt bar has 6 controls in one row (mode, matter, input, temporary, attach, send) — at <1024px it breaks. Move mode/matter/temporary into a second row inside the bar on small screens.
- Chat: user bubble and assistant card spacing (`chat-message-row`) — standardise vertical gap `--space-6`; assistant card header actions use 15–16px icons, mixed with 13px elsewhere.
- Prompt dock: send button style differs from home bar send button (`btn-dock-send-circle` vs `btn-home-bar-send-circle`) — same component.

### 4.8 Matter dashboard — `MatterDashboard.tsx`, `MatterWarRoomDashboard.css` (0 variables, 0 breakpoints)

- Title 2.15rem/700 → `.page-title`.
- Section headers use three different patterns (`section-title`, `col-title` + count pill, icon + title) → one `.section-header` (title `--text-lg` semibold + count badge + right-aligned action `.btn-ghost btn-sm`).
- "Court cases" shows backend data that is currently **fake** (hardcoded by the backend) — not a frontend fix, but don't style it as authoritative; show a "Demo data" badge until the backend is fixed.
- Two-column Chats/Files grid has no breakpoint → stack at ≤1024px.
- Empty-state boxes differ in each section → `StateView compact`.

### 4.9 Documents — `DocumentsStudio.tsx`, `DocumentsStudio.css` (0 breakpoints)

- Two feature cards where one is disabled (Translation) → once F4 is done, show one upload card + a smaller "Translation — coming soon" note.
- Upload dialog uses its own modal style and `#18181b` button with 13.5px text → shared Dialog + `.btn-primary`.
- Document rows: only "Review" action, right-aligned; status badge colours not semantic (use success for Searchable, warning for Processing, danger for low quality).

### 4.10 Document review — `DocumentReviewStudio.tsx`, `DocumentReviewStudio.css` (0 breakpoints)

- Three fixed panes (chat / document / insights) with no responsive behaviour → at ≤1024px show the document full-width with "Ask" and "Insights" as toggleable side drawers/tabs.
- Insights pane stacks: tabs → list → dimension buttons → callout; hierarchy unclear. Make "dimensions" a vertical tab list and the callout its content panel.
- 6 inline styles → classes.

### 4.11 Drafting — `DraftingStudio.tsx`, `DraftEditor.tsx`, `DraftDialogs.tsx`, `DraftingStudio.css`

- 3-pane grid `280px | minmax(380px,1fr) | 290px` → horizontal scroll below ~1000px. At ≤1200px hide the assistant pane behind a toggle; at ≤1024px make the right sidebar a drawer.
- Draft tab chips row + "Browse Templates" + suggested-template banner + floating "Edit with AI" bar + formatting toolbar = 5 bars before the document starts. Remove the disabled toolbar (F11), merge the AI bar into the paper's top as a collapsible panel, keep max 2 bars.
- Particulars list: label/badge sizes differ from Inspector particulars rows → shared `.list-row` / `.field`.
- Dialogs (template catalog, AI instructions) were styled ad-hoc during the port → move to shared Dialog.

### 4.12 Inspector — `InspectorPane.tsx`, `InspectorJudgmentDrawer.tsx`, `InspectorRightPane.css`

- Pills nav (Particulars/Cited/Statutes/Relevant) → shared Tabs.
- Context menu (⋮) items, equivalent-citations and replace dialogs → shared Dialog + menu styles.
- Statute and judgment drawers have different headers → shared Drawer.

### 4.13 Arguments — `ArgumentsStudio.tsx`, `FreeArgumentsStudio.css`

- Uses slate `#0f172a` and 8px radius buttons, different from the rest (gray-900, pill).
- Domain and perspective selects are tiny (`free-args-meta-select`, 0.75rem) inside the subtitle line (`ArgumentsStudio.tsx:242`) → move to a proper settings row/popover with labels.
- Sheet pane: rebuttal form, stale banner, copy/close buttons use their own styles → shared components.

### 4.14 Auth, 404, error pages — `sign-in`, `sign-up`, `not-found.tsx`, `error.tsx`, `global-error.tsx`, `Feedback.css`

- Sign-in/up are a bare centred Clerk widget (see F2). Apply Clerk `appearance` (`variables: { colorPrimary: '#111827', borderRadius: '10px', fontFamily: 'var(--font-inter)' }`) on `ClerkProvider` in `src/app/layout.tsx` so Clerk UI matches the app.
- 404/error cards use their own button classes (`btn-primary`/`btn-secondary` defined in `Feedback.css`) — move those to the shared `components.css` so they are the global buttons.

---

## 5. Responsiveness checklist

Test every page at **375×812**, **768×1024**, **1280×800**, **1440×900**:

- No horizontal scroll (`document.documentElement.scrollWidth <= innerWidth`).
- Tap targets ≥ 40×40px on touch widths.
- Text never below 12px.
- Files with **no** breakpoints today (must get them): `Navbar.css`, `WorkspacePage.css`, `MatterWarRoomDashboard.css`, `DocumentsStudio.css`, `DocumentReviewStudio.css`, `IntakeWorkflow.css`, `InspectorRightPane.css`, `WhatIsNextCards.css`.

---

## 6. Copy & tone

Use plain, professional language for lawyers; avoid internal/system jargon.

| Current                                                | Where                        | Suggested                                                             |
| ------------------------------------------------------ | ---------------------------- | --------------------------------------------------------------------- |
| "Synthesize Legal Battle Plan"                         | `IntakeOrchestrator.tsx:162` | "Get legal assessment"                                                |
| "Unable to Generate Legal Battle Plan"                 | `IntakeOrchestrator.tsx:88`  | "We couldn't create the assessment"                                   |
| "Two-Pass Reasoning Pipeline" badge                    | `IntakeOrchestrator.tsx:110` | "AI case intake"                                                      |
| "Launch Two-Pass Intake"                               | `src/app/page.tsx:813`       | "Start a case intake"                                                 |
| "What's next? (Lawyer Action Directives)"              | `WhatIsNextCards.tsx:32`     | "Suggested next steps"                                                |
| "Verified Legal Corpus", "SC Corpus"                   | drawers / related panel      | "Verified judgment", "Supreme Court"                                  |
| Mixed Title Case and sentence case in buttons/headings | everywhere                   | **Sentence case** everywhere ("Open workspace", "Read full judgment") |

Also: consistent date format (the app mixes `dd/mm/yyyy` and `5 Oct 2026` → use `5 Oct 2026` everywhere via `formatDateShort` in `src/lib/workspaces/view.ts`), and consistent number formatting (`en-IN`).

---

## 7. Execution order (do in this order)

1. **Tokens** — rewrite `:root` in `globals.css` (§2.1). No visual change intended yet beyond palette unification.
2. **Shared components CSS + `StateView.tsx`** (§2.2). Import `components.css` in `layout.tsx`.
3. **Replace greys/colours** file by file with tokens (one stylesheet per change; start with `WorkspacePage.css`, `MatterWarRoomDashboard.css`, `JudgmentsPage.css`, `Home.css`).
4. **Replace font sizes, spacing, radii, shadows** with tokens, file by file.
5. **Buttons** → `.btn` classes in all components (remove the ~37 bespoke button classes when unused).
6. **States, dialogs, drawers, tabs** → shared components (fixes V8, V9, V13).
   6b. **Do these first, before any polish:** P1–P3 (§3C — site/workspace unusable on phones, unstyled loading screen) and V1–V3 (§3B — wrong product name, hidden errors, navbar overflow).
7. **Flow fixes** F1–F12 (§3).
8. **Responsive** layouts (§5, plus per-page notes in §4).
9. **Copy** (§6).
10. Delete dead CSS: run a check that every class in `src/styles/*.css` is referenced in `src/**/*.tsx`; remove unused rules (e.g. the old clarification/turn-1 intake styles in `IntakeWorkflow.css` are unused).

## 8. Verification for each step

- `npm run check` and `npm run build` pass (from `frontend/`).
- Screenshot every affected page **before and after** at 1440px and 375px; nothing unintentionally moved.
- Public pages: `/`, `/judgments`, `/judgments/<id>`, `/acts`, `/intake`, `/sign-in`, a 404 URL.
- Workspace (requires sign-in and the backend on `http://localhost:8080`): `/workspaces?tab=home|chat|matter|documents|review|drafting|free-arguments`.
- Keyboard: Tab through each page — focus is visible and in a logical order; dialogs trap focus and close with Escape.
- No new console errors or CSP violations in the browser console.
