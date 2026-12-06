# Refirm Legal Draft Section — Comprehensive Codebase Audit

**Audit Date:** 2026-12-07
**Scope:**
- Workspace wrappers & persistence: `frontend/src/components/workspace/drafting/` (`DraftingStudio.tsx`, `DraftEditor.tsx`, `BlankDraftEditor.tsx`, `DraftDialogs.tsx`), `frontend/src/lib/drafting/` (`api.ts`, `blankDrafts.ts`, `markdownBridge.ts`, `types.ts`)
- Draft Editor feature module: `frontend/src/features/draft-editor/` (`extensions/`, `hooks/`, `components/`, `lib/`, `styles/`, `types/`)
- Next.js server routes: `frontend/src/app/api/drafts/` (`ai-command/route.ts`, `export-pdf/route.ts`)
- Backend REST contract check: `src/main/java/com/app/refirm/templates/controller/TemplateDraftController.java`

---

## Executive Summary

The Refirm Legal Draft Editor (Phases 1–8) delivers rich Indian legal drafting workflows (A4/Legal/Letter pagination, Cause Titles, Smart Variables, Footnotes, TOC, `/` Slash Commands, DOCX/Gotenberg PDF round-trips, AI SSE Redlines, Case Bundle grounding, Version History, Comments, and opt-in Yjs Collaboration).

This end-to-end audit identified **26 concrete defects** across persistence, HTML sanitization, AI streaming/redlining, real-time collaboration, export fidelity, responsive layout, and extension state consistency — organized below by severity and remediation batch.

---

## Batch 1 — Critical Data Loss, SSR Hydration & Export Security

### [C-1] `BlankDraftEditor` & `DraftEditor` `contentJson` / `updatedAt` Desync & Silent Template Version Reset
- **Files:** `frontend/src/components/workspace/drafting/BlankDraftEditor.tsx` (`L51-L102`), `DraftEditor.tsx` (`L213-L237`, `L398-L449`), `frontend/src/lib/drafting/blankDrafts.ts` (`L140-L175`), `frontend/src/features/draft-editor/lib/draftStorage.ts` (`L169-L176`)
- **Root Cause:**
  1. `useLegalEditor` fires `onChange` (`120ms` debounce) before `useDraftPersistence` (`1,500ms`). Both `BlankDraftEditor.handleSnapshot` and `DraftEditor.onChange`/`onSave` saved `{ html, wordCount }` while **omitting `contentJson`** and refreshing `updatedAt`. Closing the tab between `120ms` and `1,500ms` (or pressing Save before debounce) invalidated `loadRecoveryRecord` (`recoveredMs <= baselineUpdatedAt`) while reloading the older `contentJson` from storage.
  2. When backend actions (`Particulars`, `AI Populate`, `Refine`, `Authorities`) bump `draft.version` (`v1 -> v2`), `DraftEditor` switched `currentSyncKey` (`draftId:v2`) and overwrote local Tiptap edits/formatting with `markdownToEditorHtml(v2.renderedMarkdown)` with zero user confirmation or automatic preservation backup.

### [C-2] `useDraftPersistence` In-Flight Save Race, Draft-Switch Overwrite, Unmount Data Loss & Stale `latestPropsRef`
- **Files:** `frontend/src/features/draft-editor/hooks/useDraftPersistence.ts` (`L62-L85`, `L94-L118`, `L151-L209`, `L248-L252`, `L295-L302`)
- **Root Cause:**
  1. Edits arriving while `performSave` is awaiting `onPersist` call `scheduleAutosave()` without incrementing `saveSeqRef.current`; when the older save finishes, it calls `clearRecoveryRecord()` (wiping newer edits) and marks `'saved'`. On failure, it writes the stale payload over newer recovery data.
  2. Switching `draftId` while mounted leaves `timerRef.current` active, `saveSeqRef` unincremented, and `lastSavedAt` stale — causing pending edits from Draft A to persist under Draft B's metadata.
  3. Unmount cleanup clears `timerRef.current` without flushing pending edits.
  4. Synchronous `scheduleAutosave()` calls (title, status, smart variable, page setup) read stale values from `latestPropsRef.current` before React's commit `useEffect` updates it.
  5. `applyRecovery` calls `setContent(..., { emitUpdate: true })` before `onRecoverDraft` and `clearRecoveryRecord`, causing an intermediate recovery write with stale metadata followed by immediate clearance.

### [C-3] SSR Hydration Mismatches from Synchronous `localStorage` State Initializers
- **Files:** `frontend/src/features/draft-editor/hooks/useDraftPersistence.ts` (`L68-L73`), `frontend/src/features/draft-editor/hooks/useDraftComments.ts` (`L46`)
- **Root Cause:** `versions`, `recoveryOffer`, and comment `threads` read `localStorage` inside `useState(...)` initializers, producing `[]`/`null` on SSR and non-empty values on first client render.

### [C-4] Regex-Based `sanitizeHtml` SSRF / XSS Bypasses Passed to Gotenberg Chromium
- **Files:** `frontend/src/features/draft-editor/lib/sanitizeHtml.ts`, `frontend/src/app/api/drafts/export-pdf/route.ts` (`L107-L110`)
- **Root Cause:** Regex matching in `sanitizeHtml` can be bypassed via `<svg/onload=...>`, embedded `>` inside quoted attributes, omitted `<svg>`/`srcset`/`poster`/`xlink:href`, CSS escapes inside `<style>`, and strips literal `@import` words from legal prose outside `<style>`.

### [H-1] Export Fidelity & Chrome Bugs (`export-pdf/route.ts`, `docxExport.ts`, `pdfExport.ts`)
- **Gotenberg Chrome Clipping (`export-pdf/route.ts:53-62`):** `header.html` / `footer.html` lack `box-sizing: border-box`, causing `width: 100%` + `25.4mm` L/R padding to overflow `100% + 50.8mm` and clip `headerRight`/`footerRight` (`Page X of Y`).
- **`lineHeight` Dropped in DOCX (`docxExport.ts:199-203,656`):** Tiptap's `TextStyleKit` stores `lineHeight` on `textStyle` marks, not `node.attrs`, so DOCX export ignores user-selected `1.0x`/`1.15x`/`2.0x` spacing.
- **Redline Colors Overwritten in DOCX (`docxExport.ts:188-203`):** `textStyle.color` overwrites suggestion colors (`065F46` / `B91C1C`) when `textStyle` appears after suggestion marks; deleted spans also export as standard body `TextRun`s instead of OOXML revisions (`DeletedTextRun` / `InsertedTextRun` with `features: { trackRevisions: true }`).
- **Ordered List Numbering & Structural Fidelity (`docxExport.ts`):** All separate `orderedList` blocks share one `numId` without `instance` restart (so lists continue `4, 5, 6`), multi-paragraph `listItem`s re-number subsequent paragraphs, `codeBlock` content is dropped, links omit `ExternalHyperlink`, Cause Title rows lack `keepNext`/`cantSplit` and lose line breaks, and highlights (`Peach`/`Rose`) + `Inter` CSS variable fonts map inaccurately.
- **`pdfExport.ts` Gaps:** Attribute regexes (`["']([^"']*)["']`) truncate Cause Title / Smart Variable values containing apostrophes (`St. Mary's Trust`), `decodeBasicEntities` strips `<...>` placeholders, `headerLeft`–`footerRight` are missing in print fallback, and `hydrateTocBlocksInHtml` concatenates `<del>` + `<ins>` in unresolved suggestions.

---

## Batch 2 — AI Redlines, SSE Streaming & Real-Time Collaboration

### [C-5] Selection Range Drift, Multi-Block Flattening & Unmarked Breaks in `useAiEditorActions` + `TrackChanges`
- **Files:** `frontend/src/features/draft-editor/hooks/useAiEditorActions.ts` (`L202-L395`), `frontend/src/features/draft-editor/extensions/TrackChanges.ts` (`L138-L183`, `L252-L449`)
- **Root Cause:**
  1. `rangeFrom`/`rangeTo` captured pre-`fetch` are unmapped across concurrent edits/collab transactions (`tr.mapping`), and `applyAiRedline` fails to check `editor.isDestroyed` post-`await`.
  2. Concurrent `runCommand` calls abort the earlier controller cleanly, but its `finally` block resets `isStreaming`, `activeCommand`, `streamedText`, and `targetRange` on the newer active stream.
  3. `applyRedlineToTransaction` strips all existing inline marks (`bold`, `italic`, `underline`, `comment`) and deletes atom nodes (`SmartVariable`, `FootnoteReference`), collapses multi-paragraph selections, and emits unmarked `hardBreak` nodes that leak after Accept/Reject.
  4. `TrackChanges` commands check `state.doc` instead of `tr.doc` (breaking chained commands), mutate `this.storage` before `if (dispatch)`, set `activeSuggestionId = null` unconditionally after single Accept/Reject (breaking Next/Prev navigation in `ReviewSuggestionBar`), and `insertAiSuggestion` can insert block `<p>` nodes into inline textblocks.
  5. `suggestingMode` (`L482-L569`) leaves multi-block deletions, atom deletions, and paste/cut/drop untracked, strips inline formatting, and uses `from - 1`/`to + 1` offsets that split UTF-16/Devanagari clusters.

### [C-6] Real-Time Collaboration Startup Wipes `initialContent` & Clerk Resolution Destroys Live Editor
- **Files:** `frontend/src/features/draft-editor/hooks/useCollaboration.ts` (`L57-L139`), `frontend/src/features/draft-editor/hooks/useLegalEditor.ts` (`L108`, `L171-L209`, `L232-L245`)
- **Root Cause:**
  1. `session` starts `null` and populates via uncancellable `queueMicrotask`, destroying the initial editor (`content: normalizedContent`) and recreating a collab editor (`content: undefined`) with `lastAppliedSyncKey` already equal to `syncKey` — dropping `initialContent` on empty rooms.
  2. Including `currentUser` and `getToken` in memo/effect dependencies destroys & recreates `Y.Doc`, `HocuspocusProvider`, and `Editor` (leaking PaginationPlus `<style>` tags) instead of updating user awareness via `editor.commands.updateUser(...)`.
  3. Cleanup destroys `HocuspocusProvider`/`Awareness` before React destroys the ProseMirror editor and can emit `disconnected` after `offline`.

### [H-2] `/api/drafts/ai-command` Validation, Stream Lifecycle & Client SSE Parser Defects
- **Files:** `frontend/src/app/api/drafts/ai-command/route.ts` (`L51-L141`, `L185-L337`), `frontend/src/features/draft-editor/hooks/useAiEditorActions.ts` (`L298-L333`), `legalDraftPrompts.ts` (`L135-L228`)
- **Root Cause:**
  1. `route.ts` lacks body null/object/size guards, fetch timeouts/error handling, `data:` buffer flush + multi-part Gemini `parts` handling, `ReadableStream` cancel double-close guard, query-string API key exposure (`x-goog-api-key` header preferred), `OLLAMA_BASE_URL` overriding explicit `AI_PROVIDER`, and leaks raw error strings/env names.
  2. Client SSE loop crashes on `data: [DONE]` or partial final chunks without trailing `\n`, drops errors silently if `reader.cancel()` isn't run, and fails to reset `analysisCards` on `draftId` switch.
  3. `legalDraftPrompts.ts` truncates `documentContext` at `6,000` chars (below `MAX_CONTEXT_CHARS = 12,000`), hijacks full-draft commands if text happens to be selected, allows unescaped `"""` prompt injection, and routes drawer free-text queries into document mutations (`mode: 'rewrite'|'insert'`).

---

## Batch 3 — Responsive UI, Accessibility, Dialogs & Extension Polish

### [M-1] Mobile Toolbar Popover Clipping & Side Panel Overflow
- **Files:** `FormattingToolbar.tsx` (`L251-L256`, `L388-L645`), `LegalDraftEditor.tsx` (`L699-L775`), `EditorCanvas.tsx` (`L15`), `TopActionBar.tsx` (`L79`, `L381`)
- **Root Cause:** `overflow-x-auto` clips toolbar popovers (`color`, `table`, `more`) below `md:`; `EditorCanvas` lacks `min-w-0` alongside `shrink-0` sidebars under `overflow-hidden`.

### [M-2] `VersionDiffDialog` Width Clamped to `480px`, Focus Drops on `<dialog>` Close & Error Boundary Scope
- **Files:** `VersionDiffDialog.tsx` (`L55-L57`), `frontend/src/app/globals.css` (`L320-L327`), `LegalDraftEditor.tsx` (`L152-L160`, `L189`, `L426-L438`, `L668-L913`)
- **Root Cause:** `.app-dialog` clamps `<dialog>` width to `480px`; synchronous `editor.commands.focus()` runs before `<dialog>.close()`; `LegalDraftEditor` freezes initial `draftStatus`/`variableValues` in `useState`; `<EditorErrorBoundary>` wraps neither `useLegalEditor` state resets nor toolbar/dialogs.

### [M-3] Extensions & Storage Edge Cases
- **Files:** `extensions/index.ts`, `CauseTitleNode.tsx`, `SmartVariableNode.tsx`, `TocNode.tsx`, `DocumentOutline.tsx`, `SlashCommand.ts`, `CommentMark.ts`, `useDraftComments.ts`, `commentStorage.ts`, `draftStorage.ts`, `versionDiff.ts`
- **Root Cause:**
  1. `CauseTitleNode` & `SmartVariableNode` lack `renderText()`, omitting Cause Titles and variables from `getText()`, word counts, diffs, and AI context; `parseHTML` clobbers intentionally cleared fields with defaults.
  2. `StarterKit`'s `TrailingNode` conflicts with `content: 'block+ footnotes?'`; `TableOfContents` mutates heading attrs on mount (marking drafts dirty) and lacks `scrollParent`; `TocNode` triggers `circularDeepEqual` over `Editor` instances on every transaction; `DocumentOutline`/`TocNode` omit position bounds checks (`RangeError`).
  3. `CommentMark` lacks `clearable: false`, `useDraftComments` omits range checks / `draftId` cleanup on storage changes and fires side-effects inside state updaters; `SlashCommand` splits `/query` deletion and block insertion across two undo steps and runs `setSlashCommandCallbacks` every render; `versionDiff.ts` needs a `MAX_LCS_CELLS` guard; `draftStorage.ts` needs strict `null`/shape guards.

---

## Remediation Status

All three remediation batches have been implemented and verified across `frontend/`:

- [x] **Batch 1 (Persistence, Sanitization & Exports):**
  - `BlankDraftEditor.tsx` & `DraftEditor.tsx`: Persisted `contentJson` across `onChange` and `onSave` callbacks; added automatic Version History checkpoint backup (`appendVersionSnapshot`) before backend version updates overwrite canvas state.
  - `useDraftPersistence.ts` & `useDraftComments.ts`: Moved `localStorage` initialization out of `useState` initializers into `useEffect` (eliminating SSR hydration mismatches); added `editGenerationRef` + `draftId` mismatch guards on in-flight saves; added pending payload flush on unmount; added metadata overrides to `scheduleAutosave(...)` and fixed `applyRecovery` ordering.
  - `sanitizeHtml.ts`: Replaced regex sanitization with `sanitize-html` (`htmlparser2` HTML5 AST parser + strict attribute/CSS sanitization + safe `data:image/*` enforcement), keeping literal `@import` in legal body prose intact while scrubbing `<style>` CSS rules.
  - `export-pdf/route.ts`, `pdfExport.ts`, `docxExport.ts`: Added `box-sizing:border-box` on Gotenberg margin chrome headers/footers; added apostrophe-safe attribute extraction, tag-before-entity decoding, `<del>` exclusion in PDF TOC, and optional `@top-left`/`@bottom-right` print-fallback chrome; updated `docxExport.ts` to read `textStyle.lineHeight`, preserve suggestion colors and emit native OOXML `InsertedTextRun`/`DeletedTextRun` + `trackRevisions: true`, restart `orderedList` instances, indent multi-paragraph `listItem`s once, export `codeBlock` and `ExternalHyperlink`, calculate table `colwidth`, preserve `CauseTitle` `keepNext`/`cantSplit` and line breaks, and preserve `SmartVariable` formatting/headings.

- [x] **Batch 2 (AI Redlines, SSE & Collaboration):**
  - `TrackChanges.ts`: Switched `applyRedlineToTransaction` to reverse-order minimal hunk edits (`tr.addMark` / `tr.insert`) preserving existing inline formatting, `comment` marks, and atom nodes; switched commands to `tr.doc` and guarded `this.storage` mutations behind `if (dispatch)`; removed orphaned empty paragraphs on multi-paragraph suggestion reject; added `Intl.Segmenter` grapheme-safe deletion + unique sequence IDs + active-mark preservation in `suggestingMode`; updated single accept/reject to advance `activeSuggestionId` to the next pending suggestion.
  - `useAiEditorActions.ts`: Mapped `[rangeFrom, rangeTo]` across live editor transactions during streaming; fixed `abortRef` concurrent cleanup races, SSE `[DONE]` / malformed-frame / EOF buffer handling, `reader.cancel()` cleanup, and draft-switch state resets; sanitized markdown markers on `insertTextAsSuggestion`.
  - `ai-command/route.ts` & `legalDraftPrompts.ts`: Added byte-size cap (`256 KB`), strict object validation, `customInstruction` requirement, `AbortSignal.timeout(45s)` + upstream `try/catch`, `x-goog-api-key` header auth for Gemini, explicit `AI_PROVIDER` priority over `OLLAMA_BASE_URL`, sanitized upstream errors, double-close stream protection, multi-part Gemini parsing (skipping `thought` parts), `12,000`-char context support, `"""` prompt-delimiter escaping, and drawer Q&A routing (`interactionKind: 'qa'`).
  - `useCollaboration.ts` & `useLegalEditor.ts`: Stabilized Yjs/Hocuspocus session lifecycle across Clerk profile hydration using `editor.commands.updateUser(...)`, added cancellation & microtask teardown guards, seeded `initialContent` when an empty collaborative room finishes syncing (`synced`), flushed pending edits on `syncKey`/`collaboration` changes, stabilized slash-command callbacks, and placed empty-canvas mousedown carets before trailing `footnotes`.

- [x] **Batch 3 (Responsive UI, Dialogs & Extensions):**
  - `FormattingToolbar.tsx`, `SelectionBubbleMenu.tsx`, `TopActionBar.tsx`, `EditorCanvas.tsx`, `SidePanels/*`, `DocumentOutline.tsx`: Portaled `FormattingToolbar` popovers (`color`, `table`, `more`) via `@floating-ui/dom` outside `overflow-x-auto` & `backdrop-blur-md`; added `min-w-0` on `EditorCanvas` and mobile overlay drawer styling on panels; clamped `DocumentOutline` & `TocNode` selection bounds; added scroll/resize repositioning, `Escape`/outside-click dismissal, and `aria-expanded` on `SelectionBubbleMenu`; disabled Export dropdown during `isExporting`.
  - `VersionDiffDialog.tsx`, `PageSetupDialog.tsx`, `SmartVariablePickerDialog.tsx`, `KeyboardShortcutsDialog.tsx`, `EditorErrorBoundary.tsx`, `LegalDraftEditor.tsx`: Fixed `.app-dialog` `480px` clamp with explicit `min(860px, calc(100vw-32px))` on `VersionDiffDialog`, bounded dialog card heights (`max-h-[90dvh]`), fixed dialog-close editor focus timing (`requestAnimationFrame` x2), stripped `.docx` from recovery filename and cleaned up timers in `EditorErrorBoundary`, included `tableOfContentsBlock`/`pageBreak`/`horizontalRule` in import-overwrite checks, and cleaned up orphaned comment threads on full replace imports.
  - `extensions/index.ts`, `CauseTitleNode.tsx`, `SmartVariableNode.tsx`, `CommentMark.ts`, `SlashCommand.ts`, `versionDiff.ts`, `draftStorage.ts`: Disabled `StarterKit.trailingNode` (`content: 'block+ footnotes?'`), configured `TableOfContents.scrollParent`, added `renderText()` and cleared-value preservation on `CauseTitleNode` & `SmartVariableNode`, added `clearable: false` on `CommentMark`, unified slash delete+insert chains, bounded `versionDiff.ts` (`MAX_LCS_CELLS = 1_000_000`), and strengthened `draftStorage.ts` validation & `extractPlainTextFromJson`.

---

## Verification & Remaining Architectural Notes

### Latest Automated Verification (`frontend/`)
- `npm.cmd run format` -> exited `0`
- `npm.cmd run check` (`next typegen && tsc --noEmit`, `eslint .`, `prettier --check .`, `vitest run`) -> exited `0` (**14/14 test files, 80/80 tests passed**, including `11/11` in `productionHardening.test.ts`)
- `npm.cmd run build` -> exited `0` (compiled TypeScript & generated all 12 Next.js App Router pages/routes cleanly)

### Remaining Architectural Considerations (Not Changed in Scope)
- **Word `.docx` Footnotes & Images Import (`docxImport.ts`):** Importing existing `.docx` files with MS Word footnotes or embedded images relies on `mammoth` defaults; preserving footnotes cleanly requires mapping `mammoth`'s footnote markup to `tiptap-footnotes` (`ol.footnotes` / `a.footnote-ref`), and images require registering `@tiptap/extension-image`.
- **Collaborative Comment Thread Sync (`useDraftComments.ts`):** Comment threads currently persist in browser `localStorage` rather than a shared backend endpoint or Yjs `Y.Map`, so remote collaborators only see comment marks (`data-comment-thread-id`) unless backed by a shared store.
- **`EditorErrorBoundary` & `useLegalEditor` Scope (`LegalDraftEditor.tsx`):** `useLegalEditor` still owns the Tiptap `Editor` instance outside `<EditorErrorBoundary>` so `TopActionBar` / `FormattingToolbar` remain usable; catastrophic `EditorState` corruption that throws inside `useEditorState` outside the boundary would still require page reload or lifting `useLegalEditor` into a keyed child component.
- **Runtime Gotenberg PDF Check:** Docker/Gotenberg 9 PDF rendering and browser print visual layout were not executed live against a running `gotenberg` container in this verification pass.
