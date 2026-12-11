# Draft Feature – Complete Guide

> This document explains how the entire Draft feature works in ReFirm,
> from the moment a user types their problem to the moment they download a PDF.
> First read the **Simple Version**, then scroll down for the **Technical Version**.

---

## 📖 SIMPLE VERSION – What happens when a user creates a draft?

Imagine a user opens the ReFirm app and types:

> *"Amazon refused to refund my ₹8,000 order even after the product was damaged."*

Here is exactly what happens behind the scenes, step by step.

---

### Step 1 — INTAKE: "Tell me about your problem"
📁 **Folder:** `src/main/java/com/app/refirm/intake`

The app receives the user's message.
An AI called **Luna** quickly reads it and tries to figure out two things:
- What kind of legal problem is this? (consumer? criminal? banking?)
- How much money is involved?

**If something is missing (like the amount), the system asks ONE follow-up question.**
If the user doesn't provide it even after that, the system moves forward anyway — it doesn't get stuck asking forever.

This is called the **2-Strike Rule**:
- Turn 1 missing info → ask once
- Turn 2 → move forward no matter what

---

### Step 2 — TRIAGE: "Let me fully understand your case"
📁 **Folder:** `src/main/java/com/app/refirm/triage`

Now a deeper analysis begins. Two AIs work at the same time (silently):

- **AI #1 (Silent extractor):** reads the conversation and fills in a checklist of facts — who are the parties, what happened, what is the amount, what date did it happen?
- **AI #2 (Conversational):** talks to the user in a friendly way, asking for missing facts one at a time.

This continues until **70% of the required facts are collected**, at which point the system marks the case as **"READY FOR DRAFTING"**.

Also, if the user mentions words like `arrest`, `domestic violence`, `bail` → the case is immediately flagged 🚨 as an **emergency**.

The conversation history and all collected facts are saved to the database.

---

### Step 3 — RULES: "Which laws apply to this case?"
📁 **Folder:** `src/main/java/com/app/refirm/rules`
📄 **Data file:** `src/main/resources/master_rules_engine.json`

Now the system does something very smart — it checks which Indian laws actually apply to this case **without asking the AI**. It uses pure logic.

The file `master_rules_engine.json` has **163 Indian statutes** pre-loaded (like Consumer Protection Act, Banking Regulation Act, NI Act, etc.).

For the Amazon example, it would check:
- Consumer Protection Act 2019 → ₹8,000 is under ₹50 Lakh limit → ✅ **APPLICABLE** → District Consumer Commission
- Some other act → user is not a business entity → ❌ **EXCLUDED**

Each statute gets one of three verdicts:
- ✅ **APPLICABLE** — law confirmed, use it in the draft
- ⚠️ **UNVERIFIED** — probably applies, but add a caveat note
- ❌ **EXCLUDED** — does not apply, skip it

---

### Step 4 — CORE / RETRIEVAL: "Get the actual legal text"
📁 **Folder:** `src/main/java/com/app/refirm/core`
📁 **Data folder:** `src/main/resources/okf-bundles/`

After knowing WHICH laws apply, the system fetches the **actual text of those laws** from the `okf-bundles` folder.

Think of `okf-bundles` as a library of Indian statutes stored as markdown files — each section of each Act is a separate file.

The system picks only the **most relevant sections** for this case (not the entire Act — just the sections that matter for this specific dispute).

It also always adds two universal laws no matter what:
- **Limitation Act 1963** (time limits for filing)
- **Bharatiya Sakshya Adhiniyam 2023** (evidence rules)

---

### Step 5 — CORE / BRIEF GENERATION: "Write the actual draft"
📁 **Folder:** `src/main/java/com/app/refirm/core`
📄 **Key file:** `BriefGenerationService.java`

Now the AI (a powerful reasoning model called **gpt-5.6-terra**) writes the actual legal draft.

It is given three things:
1. The user's story (facts from triage)
2. The applicable statute text (from okf-bundles)
3. Any caveat notes (from rules engine)

The AI follows a **strict format** called the Refirm Universal Standard Brief:

```
## CASE VALIDATION & DE-ESCALATION        → empathy + is case viable?
## STRATEGIC MERITS, STATUTES & PRECEDENTS → which laws, which court, what precedents
## CONCRETE FINANCIAL STRATEGY             → how much to claim (₹ amounts)
## FORENSIC EVIDENCE PROTOCOL             → what evidence to collect
## EXECUTABLE ACTION PLAN & ARTIFACTS     → 4 exact steps to take
## ASSUMPTIONS MADE                        → (only if facts were incomplete)
```

The AI is also given strict rules — for example:
- Never say "I am an AI"
- Never make up fake case citations
- Always cite the exact section number, not just the Act name
- Always give a rupee amount estimate, never say "let the judge decide"

---

### Step 6 — TEMPLATES: "Pick the right document format"
📁 **Folder:** `src/main/java/com/app/refirm/templates`
📁 **Data folder:** `src/main/resources/okf-templates/`

For the actual **legal document** (like a formal consumer complaint, a legal notice, an appeal), the system picks a pre-designed template.

There are **45 templates** covering different document types:
- Legal Notices
- Consumer Complaints
- Appeals
- Written Statements
- etc.

Each template is a skeleton with placeholders like `{{FACT:client_name}}` and `{{AI_BLOCK:statutory_grounds}}`.

The system fills in the facts and AI-generated content into these placeholders to produce the final formatted legal document.

---

### Step 7 — WORKSPACE: "Save and work on the live draft"
📁 **Folder:** `src/main/java/com/app/refirm/workspace`

Everything created so far is stored in a **Workspace** — think of it as the user's personal draft session.

A workspace stores:
- Which template was selected
- All the facts collected
- The AI-generated sections
- Uploaded documents (if any)
- The current state of the draft

The user can:
- Edit any section
- Upload supporting documents (invoices, screenshots, court notices)
- Ask the AI to rewrite a section
- Resume editing later (the workspace is saved to the database)

The system also has an **ingestion** engine that reads uploaded PDFs/images, runs OCR, and extracts additional facts automatically.

---

### Step 8 — EXPORT: "Download the final document"
📁 **Folder:** `src/main/java/com/app/refirm/export`

When the user is happy with the draft, they click "Download".

The system:
1. Takes the final markdown draft
2. Converts it to **styled HTML** (with Times New Roman font, A4 page layout, page numbers, "CONFIDENTIAL & PRIVILEGED" footer)
3. Renders it as a **PDF** using a tool called PdfBox
4. The user downloads `Refirm_Legal_Strategy.pdf`

Alternatively, the user can download it as a **DOCX** file (Word document).

---

## 🗺️ FULL PIPELINE AT A GLANCE

```
User types problem
       ↓
 /intake
 Luna AI extracts basic facts
 2-Strike rule → ask once if missing, then move forward
       ↓
 /triage
 Silent AI fills fact checklist
 Conversational AI chats with user
 Emergency detection (keywords)
 70% facts collected → READY_FOR_DRAFTING
       ↓
 /rules  +  master_rules_engine.json
 Which of 163 Indian statutes apply?
 Which court has jurisdiction?
 Any time limits or preconditions?
 → APPLICABLE / UNVERIFIED / EXCLUDED
       ↓
 /core  +  okf-bundles/
 Fetch actual text of applicable statute sections
 Add Limitation Act + Evidence Act always
       ↓
 /core (BriefGenerationService)
 AI writes the full legal brief
 Strict format: 5-6 mandatory sections
 Exact rupee amounts, exact section citations
       ↓
 /templates  +  okf-templates/
 Pick the right document template (45 available)
 Fill in facts + AI content into placeholders
       ↓
 /workspace
 Save everything as a live draft session
 User can edit, upload docs, ask AI to refine
       ↓
 /export
 Markdown → HTML → PDF or DOCX
 User downloads final legal document
```

---
---

## ⚙️ TECHNICAL VERSION – Which file does what?

### `/intake` – Entry Point

| File | Purpose |
|------|---------|
| `IntakeController.java` | REST endpoint `POST /api/intake` — receives user's story and turn number |
| `IntakeOrchestratorService.java` | Implements **2-Strike policy**: Turn 1 with missing domain/amount → ask clarification. Turn 2+ → fail-open and pass to triage regardless. |
| `LunaFactExtractorService.java` | Calls the **Luna LLM** to extract `domain` and `disputeAmount` from raw user text into an `ExtractedFactsDTO`. |
| `IntakeRequest.java` | DTO carrying `userStory` (string) and `intakeTurn` (integer). |
| `IntakeResponse.java` | Either `needsClarification(message)` or `completed(brief)`. |

**Key logic:** If `facts.domain() == UNKNOWN || facts.disputeAmount() == null` on turn ≤ 1 → return clarification. Otherwise → `triageService.processIntakePipeline()`.

---

### `/triage` – Case Analysis Pipeline

| File | Purpose |
|------|---------|
| `TriageController.java` | REST endpoints: `POST /triage/session` (create), `POST /triage/session/{id}/message` (send message), `POST /triage/session/{id}/force-complete` |
| `TriageService.java` | Core service. 5-stage pipeline per message: emergency detection → silent extraction → completion gate → conversational reply → persist. |
| `TriageSession.java` (entity) | JPA entity stored in DB: `sessionId`, `clerkUserId`, `issueCategory`, `isEmergency`, `isComplete`, `status`, `gatheredFacts` (JSON), `chatHistory` |
| `ConversationTurn.java` | Each chat turn stored: `role` (USER/AI/SYSTEM), `message`, `timestamp` |
| `FactExtractor.java` / `OpenAiFactExtractor.java` | Extracts structured facts from raw text using **gpt-6-luna** with stateless prompt. |
| `BriefGenerator.java` / `OpenAiBriefGenerator.java` | Generates the initial legal brief after triage is complete. |
| `ForumResolver.java` / `DslForumResolver.java` | Resolves which legal forum (court/tribunal) is applicable. Uses a DSL config. |
| `StatuteRetriever.java` / `OkfStatuteRetrieverAdapter.java` | Retrieves applicable statute sections from `okf-bundles`. |
| `CategoryFactRequirements.java` | Per-category checklist of required facts. CONSUMER needs: `party_name`, `disputed_amount`, `service_type`, etc. Used to calculate `coveragePercent`. |

**Completion gate:** `resolvedCategory != UNKNOWN && coveragePercent >= 70` → `session.status = READY_FOR_DRAFTING`

**Two LLM calls per message:**
1. `extractionClient` (gpt-6-luna, stateless) → `TriageEvaluation` JSON with updated `FactChecklist`
2. `conversationClient` (gpt-6-luna, stateful with `MessageChatMemoryAdvisor`) → friendly text reply to user

---

### `/rules` – Legal Rules Engine

| File | Purpose |
|------|---------|
| `StatuteRegistry.java` | Loads `master_rules_engine.json` at startup via `@PostConstruct`. Builds two in-memory maps: `ruleCache` (statute name → `StatuteRule`) and `domainRuleCache` (domain → statutes map). |
| `StatuteRuleEvaluator.java` | Runs all registered `RuleSpecification` beans against one statute. Short-circuits on `EXCLUDED`. Accumulates `UNVERIFIED` caveats. Returns tri-state `EvaluationDecision`. |
| `RuleSpecification.java` | Interface: `evaluate(StatuteRule rule, ExtractedFactsDTO facts) → EvaluationDecision` |
| `PecuniarySpecification.java` | Checks if `facts.disputeAmount()` is within the statute's `minimum_threshold` and `maximum_threshold`. |
| `PhysicalSizeSpecification.java` | Checks for size/volume-based exemptions. |
| `StatuteRule.java` | Record: `statuteName`, `territorialExtent`, `ApplicationScope`, `PecuniaryJurisdiction`, `JurisdictionalRouting`, `StatutoryPreconditions`, `nonObstanteOverrides`. |
| `MaintainabilityBarRule.java` | Limitation periods, mandatory pre-filing requirements (e.g. 15-day notice period). |
| `EvaluationDecision.java` | Record: `statuteName`, `RuleEvaluationStatus` (APPLICABLE / UNVERIFIED_APPLICABLE / EXCLUDED), `caveats` list, `rationale` string. |

**Data file:** `src/main/resources/master_rules_engine.json`
- 5,327 lines | 163 statutes | 13 legal domains + `CROSS_CUTTING`
- Each statute has: `application`, `pecuniary_jurisdiction`, `jurisdictional_routing`, `statutory_preconditions`, `non_obstante_overrides`
- Each domain has: `maintainability_and_bar_checks` (limitation periods, pre-filing requirements)

---

### `/core` – Shared Engine

| File | Purpose |
|------|---------|
| `LegalRetrievalService.java` | **The OKF retrieval engine.** Loads all `.md` files from `okf-bundles/{DOMAIN}/{statute}/{section}.md` at startup into `okfCache`. Runs **3-bucket retrieval**: Bucket 1 (affirmative claim sections), Bucket 2 (adversarial bar sections from rules engine), Bucket 3 (universal: Limitation Act + BSA). Returns `RetrievalResult` with the statute pack text string. |
| `BriefGenerationService.java` | **The AI drafter.** Receives user story + statute pack + caveats → builds XML-tagged user prompt → calls `gpt-5.6-terra` with `SYSTEM_PROMPT` → returns formatted markdown brief. Enforces the 6-section Refirm Brief format via system prompt. |
| `DocumentExportService.java` | Handles DOCX export from HTML. |
| `LegalIngestionService.java` | Ingests legal documents uploaded by the user into the workspace. |
| `AiConfig.java` | Configures named `ChatClient` beans: `lunaChatClient`, `extractionChatClient`, `conversationChatClient`, `reasoningChatClient` — each wired to a different model/temperature. |
| `MinioConfig.java` | Configures MinIO (S3-compatible) object storage for file uploads. |

**Data folder:** `src/main/resources/okf-bundles/{DOMAIN}/{act_name}/{section_N}.md`
- Each `.md` file = one section of one Act, with YAML frontmatter (`section:`, `heading:`)
- Loaded into memory at startup, served from cache
- Optional `index.json` per statute: maps causes-of-action → specific section files + trigger keywords

**Models used:**
- `gpt-6-luna` — fast extraction and conversation (triage)
- `gpt-5.6-terra` — deep reasoning for final brief generation

---

### `/templates` – Static Template Library

| File | Purpose |
|------|---------|
| `TemplateDraftController.java` | REST endpoints: list templates, start template draft, AI-populate a block, manual edit a block. |
| `TemplateRegistryService.java` | Loads `master_templates.json` (10 entries) + scans `**/manifest.json` (35 entries) → 45 total templates in memory. |
| `HybridTemplateDraftService.java` | Orchestrates template-based drafting: resolve facts → AI-populate each block → render skeleton. |
| `TemplateRenderer.java` | Replaces `{{FACT:key}}` and `{{AI_BLOCK:key}}` placeholders in the skeleton markdown with actual values. |
| `TemplateFactResolver.java` | Maps fact keys to their data sources: `currentDate`, `perspectiveClient.name`, `disputeAmount`, `MANUAL`. |
| `TemplateRecommendationService.java` | Suggests templates based on triage category and gathered facts. |
| `WorkspaceDraft.java` (entity) | JPA entity: `templateId`, `selectedFacts` (JSON), `generatedBlocks` (JSON), `status`. |

**Data folder:** `src/main/resources/okf-templates/`
- `master_templates.json` — 10 template definitions with embedded skeletons
- `{DOMAIN}/{name}/manifest.json` — 35 modular template metadata files
- `{DOMAIN}/{name}/skeleton.md` — 35 markdown skeletons with `{{FACT:}}` and `{{AI_BLOCK:}}` placeholders

---

### `/workspace` – Live Draft Session

| File | Purpose |
|------|---------|
| `WorkspaceController.java` | REST endpoints: create workspace, fetch workspace, update facts, AI chat, promote to export-ready. |
| `WorkspaceOrchestratorService.java` | Coordinates the full drafting flow: create → ingest → reconcile facts → invoke AI → persist. |
| `WorkspaceAssistantService.java` | Handles chat-style AI interactions within a workspace. Routes prompts, calls LLM, stores `WorkspaceChatResponse`. |
| `FactReconcilerService.java` | Merges user-provided fact overrides with automatically extracted facts. Resolves conflicts. |
| `WorkspacePromptRouterService.java` | Decides which prompt type to send: refinement, question-answering, or section rewrite. |
| `LegalWorkspace.java` (entity) | JPA entity: `workspaceId`, `templateId`, `mode`, `status`, `factLedger` (JSON), `generatedBlocks` (JSON). |
| `WorkspaceDocument.java` (entity) | Uploaded document: `filename`, `mimeType`, `ingestionStatus`, `extractedText`, `okfIndex` (JSON). |
| `WorkspaceDocumentPage.java` (entity) | One page: `pageNumber`, `rawText`, `ocrText`, `pinnedCitations`. |
| `PdfBoxDocumentPageExtractor.java` | Extracts pages from uploaded PDFs using Apache PdfBox. |
| `OpenAiDocumentOkfIndexer.java` | Uses AI to build a structured OKF index from extracted page text. |
| `OcrQualityGate.java` | Validates OCR quality. Rejects pages below quality threshold. |

---

### `/export` – Final Document Output

| File | Purpose |
|------|---------|
| `ExportController.java` | REST endpoints: `POST /export/pdf` (markdown or HTML → PDF bytes), `POST /export/docx` (HTML → DOCX bytes). Sets `Content-Disposition: attachment` headers. |
| `PdfExportService.java` | **5-step PDF pipeline:** (1) Sanitize markdown (strip code fences, replace `₹` with `Rs.`). (2) Parse markdown → HTML using **Flexmark**. (3) Wrap in full A4 HTML with Times New Roman, page numbers, "CONFIDENTIAL & PRIVILEGED" footer. (4) Parse HTML → W3C DOM using **JSoup**. (5) Render DOM → PDF bytes using **OpenHTMLToPDF + PdfBox**. |
| `DocumentExportService.java` (in `/core`) | DOCX export — accepts HTML → returns DOCX bytes. |

**Output filenames:** `Refirm_Legal_Strategy.pdf` or `Legal_Brief.docx`

---

## 🗄️ Database Tables

| Table | Owned by | Stores |
|-------|----------|--------|
| `triage_session` | `/triage` | Session per user: facts, emergency flag, status, chat history |
| `conversation_turn` | `/triage` | Each message exchanged (USER / AI / SYSTEM) |
| `workspace_draft` | `/templates` | Template-based draft: template ID, facts, generated blocks |
| `legal_workspace` | `/workspace` | Full workspace session: mode, status, fact ledger, generated blocks |
| `workspace_document` | `/workspace` | Uploaded documents and their OKF index |
| `workspace_document_page` | `/workspace` | Individual pages of uploaded documents |
| `workspace_saved_authority` | `/workspace` | Saved legal citations pinned by the user |

---

## 📦 Resource Files

| File / Folder | Used by | Contains |
|---------------|---------|---------|
| `master_rules_engine.json` | `/rules` | 163 Indian statutes: jurisdiction, limits, preconditions |
| `okf-bundles/{DOMAIN}/` | `/core` | Actual statute section text as `.md` files |
| `okf-templates/master_templates.json` | `/templates` | 10 master template definitions |
| `okf-templates/{DOMAIN}/{name}/manifest.json` | `/templates` | 35 modular template metadata files |
| `okf-templates/{DOMAIN}/{name}/skeleton.md` | `/templates` | 35 markdown skeletons with `{{placeholders}}` |
| `okf-precedents/verified_precedents_catalog.json` | `/arguments` | Sample judgments for argument builder |
| `okf-precedents/topic_issue_taxonomy.json` | `/arguments` | Legal issue taxonomy hierarchy |
| `okf-precedents/pari_materia_crosswalk.json` | `/arguments` | Cross-domain legal topic mapping |

---

## 🤖 AI Models Used

| Model | Used for | Character |
|-------|----------|-----------|
| `gpt-6-luna` | Fact extraction (silent, stateless) | Fast JSON extractor |
| `gpt-6-luna` | Conversation (stateful with memory) | Empathetic, friendly intake advocate |
| `gpt-5.6-terra` | Brief & draft generation | Authoritative Supreme Court litigator persona |

---

*Last updated: November 2026*
