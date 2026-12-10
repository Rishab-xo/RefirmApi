# Courtroom Argument Feature

This guide explains the **Argument Preparation** feature from two levels:
- **Part 1 (Easy Guide):** Plain-English explanation of what the feature does and how the workflow runs.
- **Part 2 (Technical Overview):** Short, clear look at how OKF, Terra, Firewall, DB, key files, and APIs fit together.

---

# Part 1: Easy Guide (Non-Technical)

## 1. What Does This Feature Do?

Before going to court, a lawyer needs clear talking points, supporting laws, past court decisions, and answers ready for the judge. This feature builds that entire **Courtroom Argument Sheet** automatically from the case details.

Every generated sheet can include **6 practical parts**:

| Section | Plain Meaning |
| :--- | :--- |
| **1. 60-Second Opening Pitch** | What the lawyer says in the first minute when the hearing starts. |
| **2. Legal Issues Framed** | The main legal questions the judge has to decide, and who has to prove what. |
| **2B. Applicable Laws Table** | A clean table of the exact Acts and Sections being used in the argument. |
| **3. Core Arguments** | Step-by-step legal points backed by laws, past court judgments, and uploaded case files. |
| **4. Rebuttal Matrix** | What the opposite lawyer will probably argue — paired with our reply. |
| **5. Judge's Tough Questions** | Tricky questions the judge might ask from the bench, with ready courtroom answers. |
| **6. Document Checklist** | Up to 6 key documents/proofs the lawyer should carry to court. |

---

## 2. How the Workflow Works (Simple View)

```mermaid
flowchart TD
    A(["1. Lawyer asks for arguments (in Chat or via Button)"]) --> B["2. Check which side we represent (Petitioner or Respondent)"]
    B --> C["3. Collect all trusted material (Case Facts + Laws + Past Judgments + Uploaded Files)"]
    C --> D["4. AI writes the Argument Sheet using only that trusted material"]
    D --> E["5. Safety Checker removes any fake case names or missing file names"]
    E --> F["6. Format cleanly and save as a new version (v1, v2, v3...)"]
    F --> G(["7. Show Argument Sheet to the Lawyer"])
```

### What happens at each step?

1. **Lawyer asks for arguments:**  
   The lawyer either sends a chat message (for example, *"Prepare arguments for bail"*) or clicks the **Generate Arguments** option in the workspace. If the message includes new facts about the case, the system updates the case summary first.
2. **Choose the right side:**  
   The system figures out whether we are fighting **for the Petitioner/Claimant** or **defending the Respondent/Accused** (it even picks up hints like *"oppose bail"* directly from the prompt).
3. **Protect against mixing cases (Quick Consult mode):**  
   If a lawyer switches to a completely unrelated topic in the same quick chat, the system notices the topic switch and avoids mixing facts from the previous question.
4. **Gather legal proof before calling AI:**  
   Before asking the AI to write a single word, the backend collects:
   - **Relevant Laws:** Matching sections from Indian Acts.
   - **Real Past Judgments:** First checks judgments uploaded by the lawyer, then searches our verified judgment library.
   - **Case Evidence Files:** Relevant PDFs/documents uploaded into this case (ignores unrelated files).
5. **AI writes the courtroom sheet:**  
   The AI uses those verified laws, judgments, and facts to write courtroom-ready arguments. *(If the lawyer asks for only one part, like "give me only rebuttals", it builds just that part.)*
6. **Safety Check (No Hallucinations):**  
   A strict rule-based checker scans the AI's output before showing it:
   - Removes obviously fake case citations.
   - Flags any document filename that was not actually uploaded in the case.
7. **Format & Save:**  
   Saves the result in the database as `v1`, `v2`, `v3`... and shows it to the lawyer.

---

## 3. Extra Actions a Lawyer Can Take Later

- **Add a Reply to a Specific Opponent Point:**  
  If the opposite side brings up a new argument later, the lawyer can type just that point. The system writes **one targeted counter-reply** and adds it to the Rebuttal table without changing the rest of the sheet.
- **Edit & Lock a Submission (0 AI Cost):**  
  The lawyer can manually rewrite any argument point and mark it as **Locked** without calling the AI at all.
- **Add, Swap, or Remove a Judgment Citation:**  
  From the right-side Inspector panel, the lawyer can insert a verified judgment into the sheet, replace an existing one, or remove it.
- **Automatic Outdated ("Stale") Warning:**  
  If the lawyer later updates case facts or switches sides (Petitioner vs. Respondent), the sheet automatically shows a **Stale Warning** banner asking them to regenerate.

---
---

# Part 2: Technical Overview (Short & Clear)

## 4. How Main Components Work Together

```text
Chat / REST API ─▶ ArgumentPrepService ─┬─▶ OKF Statutes & Rules (LegalRetrievalService)
                                        ├─▶ Precedents (Uploaded PDFs + DB + Crosswalk)
                                        └─▶ Terra AI (gpt-5.6-terra) ─▶ Authority Firewall ─▶ Renderer ─▶ PostgreSQL
```

1. **Routing (`WorkspacePromptRouterService` / `ArgumentPrepController`):**
   - Chat requests with argument intent (or follow-ups) go through `WorkspacePromptRouterService` (updates case facts first if new facts are present), then call `ArgumentPrepService`. Direct API calls hit `ArgumentPrepController`.

2. **OKF Statutes & Rules (`LegalRetrievalService`):**
   - Loads verified Bare Act sections from **OKF bundles** (`okf-bundles/*.md`) and maintainability/limitation rules from `master_rules_engine.json`.
   - Builds the governing `allowedStatutes` list and `triggeredBarDirectives` before calling AI.

3. **Precedent Finder (`WorkspaceUploadedPrecedentProvider` + `okf-precedents`):**
   - Finds real judgments in 3 steps: **(1)** Uploaded `JUDGMENT_PRECEDENT` PDFs -> **(2)** PostgreSQL `legal_precedent_index` (using `PariMateriaCrosswalkService` to match old/new codes like IPC↔BNS, CrPC↔BNSS, IEA↔BSA) -> **(3)** In-memory `okf-precedents/verified_precedents_catalog.json` fallback.

4. **Terra Generation Pipeline (`ArgumentPrepService` + `gpt-5.6-terra`):**
   - **Primary (Terra Path):** Sends a static system prompt + structured context (facts, OKF laws, precedents, vault docs, prior sheet) to `reasoningChatClient` (`gpt-5.6-terra`) to generate natural courtroom Markdown. Keeps up to 4 topic clusters in memory (`workspaceTopicClusters`) for prompt caching.
   - **Fallbacks:** If Terra returns JSON instead of Markdown, it parses `ArgumentDossier`; if AI is offline, a rule-based fallback builds a basic sheet.
   - **Post-Terra OKF Check:** Scans Terra's output for any newly cited `(Act, Section)` and adds matching OKF provisions into the statute table.

5. **Authority Firewall (`AuthorityFirewallSanitizer`):**
   - Strips fake or placeholder case citations (like `"Fake Corp"`, `"XYZ v. ABC"`, `"SCC 999"`).
   - Tags verified DB/uploaded cases as `[Verified in Corpus]`.
   - Checks every cited filename (`.pdf`, `.docx`, etc.) against uploaded workspace files — unverified files are replaced with `[Unverified document - not found in vault]` (or `NONE_UPLOADED`).

6. **Formatter (`ArgumentMarkdownRenderer`):**
   - Formats the final Markdown and attaches the **Section 2B Applicable Laws Table** and citation coverage notes.

---

## 5. Database & Key Files

### Database (Neon PostgreSQL)
| Table | Purpose in Arguments |
| :--- | :--- |
| **`workspace_argument_sheets`** | Saves every version (`v1`, `v2`...) with `argument_dossier` (`jsonb`), `locked_submission_ids` (`jsonb`), and `rendered_markdown` (`TEXT`). |
| **`legal_workspaces`** | Reads case title, `fact_ledger`, `party_perspective`, `latest_drafting_context`, and `chat_history`. |
| **`workspace_documents`** | Reads uploaded evidence PDFs and uploaded `JUDGMENT_PRECEDENT` files. |
| **`legal_precedent_index`** | Fast full-text + statute-tuple search index for verified court judgments. |



### Key Code Files
| File | What It Does |
| :--- | :--- |
| `arguments/controller/ArgumentPrepController.java` | REST endpoints for arguments |
| `arguments/service/ArgumentPrepService.java` | Main orchestrator (OKF + Precedents + Terra + Fallback + Save) |
| `arguments/service/AuthorityFirewallSanitizer.java` | Removes fake citations & unverified filenames |
| `arguments/service/ArgumentMarkdownRenderer.java` | Formats Markdown & Section 2B statute table |
| `arguments/service/WorkspaceUploadedPrecedentProvider.java` | 3-tier verified judgment lookup |
| `arguments/entity/WorkspaceArgumentSheet.java` | JPA entity for `workspace_argument_sheets` + stale check |
| `workspace/service/WorkspacePromptRouterService.java` | Routes chat prompts to Arguments |
| `core/service/LegalRetrievalService.java` | Loads OKF statutes & rules engine |
| `inspector/service/InspectorService.java` | Handles `USE_IN_DRAFT`, `REPLACE`, `REMOVE` citation actions |

*(Note: `src/main/resources/okf-templates/` is used for **Drafts**, not Arguments.)*

---

## 6. API Endpoints

Base prefix: `/api/v1.0` (controller accepts both `/workspaces/...` and `/api/v1.0/workspaces/...`)

| Method | Endpoint | What It Does |
| :--- | :--- | :--- |
| `POST` | `/workspaces/{workspaceId}/arguments` | Generate a new argument sheet version |
| `GET` | `/workspaces/{workspaceId}/arguments` | List all argument sheets for the workspace |
| `GET` | `/workspaces/{workspaceId}/arguments/{sheetId}` | Get a specific argument sheet |
| `POST` | `/workspaces/{workspaceId}/arguments/{sheetId}/rebuttals` | Add one targeted counter-rebuttal (`REB_N`) |
| `PATCH` | `/workspaces/{workspaceId}/arguments/{sheetId}/submissions/{submissionId}` | Edit/lock one submission manually (`0` AI tokens) |
| `POST` | `/workspaces/{workspaceId}/arguments/{sheetId}/citations/mutate` | Add, replace, or remove a citation |
z