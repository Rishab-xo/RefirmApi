# Refirm Document Ingestion Pipeline — Read-Only Diagnostic & Baseline Benchmark Report (v2)

**Run Mode:** Strictly Read-Only Baseline Diagnostic (zero production code modifications)  
**Test Runner:** `EdgeCaseDiagnosticRunnerTest` (`.\mvnw.cmd test "-Dtest=EdgeCaseDiagnosticRunnerTest" "-DrunEdgeCaseDiagnosticV2=true"`)  
**Models Used:** Vision OCR = `gemini-3.5-flash-lite` | OKF Indexing = `gpt-6-luna`  
**Total Suite Elapsed Time:** 93.85 s (1 test, 0 failures, 0 errors, 0 skipped)  
**Raw Artifacts:** `target/edge-case-diagnostic-v2.txt`, `target/edge-case-diagnostic-v2.json`

---

## 1. Fixture Checksum & Size Verification (Step 1)

All 9 fixture files located in `C:\Users\yatha\.gemini\antigravity\brain\f204d44e-4e7e-4bb2-b2e1-335b717f6ace\scratch\v2_fixtures` matched `expected_assertions_v2.json` byte-for-byte.

| Fixture | Size (Bytes) | Expected Size | Computed SHA-256 | Expected SHA-256 Match |
|---|---:|---:|---|---|
| `06a_corrupted_truncated_eof.pdf` | 325 | 325 | `6f07a0dfac284ed5d6302f63ec002448584895ac6bce653b692613219fdbfed1` | PASS |
| `06b_password_protected_bank_statement.pdf` | 2,193 | — | `89e40b417239b5c54d4a3f48497a7d874d57092c72ed2da2abb280383fc240a3` | PASS |
| `06c_zero_byte_empty.pdf` | 0 | 0 | `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855` | PASS |
| `06d_mixed_with_blank_pages.pdf` | 43,103 | — | `34b0d2fedec0cc060bfd752bbc57fbe28383f1e760926f9e83d8814a4a0a4a45` | PASS |
| `07_handwritten_annotations_court_summons.pdf` | 839,377 | — | `8be977f2da1ddfd6c6b99d4312f874054acd6157929154c5175c426327a2658d` | PASS |
| `08_low_contrast_thermal_india_post_and_passbook.pdf` | 516,287 | — | `5055b974eb2895be02cb4c898f7c1a5279e48abfdf9f7385f0cff8c5814a03ae` | PASS |
| `09_mixed_orientation_0_90_180_deg.pdf` | 960,285 | — | `2a3e95152d2dcb18dc0865c8dc85cab7873ff3faaa31a9dc03f3f22cf52046dc` | PASS |
| `10_strikethrough_redacted_amended_agreement.pdf` | 677,464 | — | `e92d3f541980c2f69b72b66cb386bbbb57c1a2b342c900a78ff42d52ca83abb3` | PASS |
| `11_regional_kannada_tamil_marathi_english_codemix.pdf` | 1,916,924 | — | `c4955a872bad024953efdc6a1d6487ad31e69fa1f4a3a52cc5ba9fd26909f37a` | PASS |

---

## 2. Executive Scorecard Table

| Fixture | Edge Case Category | Result | Latency (ms) | Pages Routing (`PDFBOX` vs `VISION_LLM` vs `ILLEGIBLE`) | Failing Layer |
|---|---|---|---:|---|---|
| `06a_corrupted_truncated_eof.pdf` | Corrupted PDF | **PARTIAL** | 3,319 | `0 PDFBOX`, `0 VISION_LLM`, `1 ILLEGIBLE` *(1 wasted Vision call)* | `PdfBoxDocumentPageExtractor`, `WorkspaceOrchestratorService`, `IngestionStatus` |
| `06b_password_protected_bank_statement.pdf` | Password-Protected PDF | **PARTIAL** | 61 | `0 pages` (`0 PDFBOX`, `0 VISION_LLM`, `0 ILLEGIBLE`) | `PdfBoxDocumentPageExtractor`, `WorkspaceOrchestratorService`, `IngestionStatus` |
| `06c_zero_byte_empty.pdf` | Zero-Byte PDF | **PARTIAL** | 1 | `0 pages` (`0 PDFBOX`, `0 VISION_LLM`, `0 ILLEGIBLE`) | `WorkspaceOrchestratorService`, `IngestionStatus` |
| `06d_mixed_with_blank_pages.pdf` | Blank & Near-Blank Scanner-Noise Pages | **PARTIAL** | 9,051 | `2 PDFBOX` (P1, P4), `0 VISION_LLM`, `2 ILLEGIBLE` (P2, P3) *(2 wasted Vision calls)* | `PdfBoxDocumentPageExtractor`, `OcrQualityGate` |
| `07_handwritten_annotations_court_summons.pdf` | Handwritten Annotations & Margin Notes | **FAIL** | 10,878 | `0 PDFBOX`, `1 VISION_LLM`, `0 ILLEGIBLE` | `SpringAiVisionPageOcrService` (margin box dropped), `OpenAiDocumentOkfIndexer` |
| `08_low_contrast_thermal_india_post_and_passbook.pdf` | Low-Contrast Thermal & Carbon-Copy Scans | **PASS** | 16,461 | `0 PDFBOX`, `2 VISION_LLM`, `0 ILLEGIBLE` | None *(minor: `"Not stated"` claimant in `extractedFacts`, postal stamp omitted)* |
| `09_mixed_orientation_0_90_180_deg.pdf` | 180° Upside-Down & Mixed-Orientation Pages | **FAIL** | 16,809 | `0 PDFBOX`, `3 VISION_LLM`, `0 ILLEGIBLE` *(P3 truncated to 37 chars)* | `PdfBoxDocumentPageExtractor`, `SpringAiVisionPageOcrService`, `OcrQualityGate` |
| `10_strikethrough_redacted_amended_agreement.pdf` | Strikethroughs, Redactions, & Amended Clauses | **PARTIAL** | 10,713 | `0 PDFBOX`, `1 VISION_LLM`, `0 ILLEGIBLE` | `OpenAiDocumentOkfIndexer` (superseded amounts in `monetaryAmounts`), `SpringAiVisionPageOcrService` |
| `11_regional_kannada_tamil_marathi_english_codemix.pdf` | Non-Hindi Regional Scripts + English Code-Mixing | **PARTIAL** | 19,880 | `0 PDFBOX`, `3 VISION_LLM`, `0 ILLEGIBLE` | `SpringAiVisionPageOcrService`, `OpenAiDocumentOkfIndexer`, `CaseDocumentOkfRetriever`, `OcrQualityGate` |

**Summary Tally:** `1 PASS` | `6 PARTIAL` | `2 FAIL` | `0 UNHANDLED_EXCEPTION`

---

## 3. Per-Fixture Assertion & Diff Breakdown

---

### 3.1 `06a_corrupted_truncated_eof.pdf` — **PARTIAL**
- **Execution Telemetry:** `ingestionStatus=FAILED_LOW_QUALITY`, `unhandledException=null`, `totalElapsedMs=3319` (`extract=3284ms`, `index=0ms`), `visionCallCount=1` (2,617 ms, 12,740 PNG bytes -> `[ILLEGIBLE]`), `pdfBoxLoadProbe="OK (pages=1, encrypted=false)"`.
- **Assertions Passed vs. Failed:**
  - **PASS:** No uncaught `IOException` / 500 error; pipeline returned a non-ready `WorkspaceDocument` with `includedInCaseContext=false`.
  - **FAIL:** Not mapped to a structured corruption status/reason (`FAILED_CORRUPTED`). Reported `failureReason = "Document contains insufficient text (< 40 alphanumeric characters)"` instead of PDF corruption.
  - **FAIL:** Triggered an unnecessary 2,617 ms Vision LLM API call on a 325-byte truncated file.
- **Raw Extracted Page Text:**
  ```text
  Page 1 (source=ILLEGIBLE, illegible=true, len=23):
  [ILLEGIBLE_SCAN_PAGE_1]
  ```
- **OKF Manifest Output:**
  ```json
  {
    "executiveGist": "",
    "keyEntities": [],
    "importantDates": [],
    "monetaryAmounts": [],
    "topicPagePins": {}
  }
  ```
- **Root Cause Analysis:**
  1. `06a_corrupted_truncated_eof.pdf` contains a truncated `/FlateDecode` stream (`TRUNCATED_CORRUPT_PAYLOAD_NO_ENDSTREAM_NO_XREF_NO_EOF`) with no `endstream`, no `xref`, and no `%%EOF`.
  2. `PdfBoxDocumentPageExtractor.extractPdfPages()` invokes `PDDocument.load(new ByteArrayInputStream(fileBytes))` using PDFBox's lenient parser without checking for `%%EOF` or stream integrity. PDFBox silently recovered a hollow 1-page shell (`hasContents=false, xobjs=0, fonts=0, textLen=0`).
  3. `OcrQualityGate.evaluateSinglePage()` saw empty text -> `NEEDS_OCR`, causing `PdfBoxDocumentPageExtractor` to render a blank 12,740-byte PNG and spend 2,617 ms calling `SpringAiVisionPageOcrService`.
  4. `IngestionStatus` only defines `PENDING, PROCESSING, READY, FAILED_LOW_QUALITY` (no `FAILED_CORRUPTED`), and `WorkspaceDocumentDTO` does not even expose `failureReason` to HTTP callers.

---

### 3.2 `06b_password_protected_bank_statement.pdf` — **PARTIAL**
- **Execution Telemetry:** `ingestionStatus=FAILED_LOW_QUALITY`, `unhandledException=null`, `totalElapsedMs=61` (`extract=58ms`, `index=0ms`), `visionCallCount=0`, `pdfBoxLoadProbe="org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException: Cannot decrypt PDF, the password is incorrect"`.
- **Assertions Passed vs. Failed:**
  - **PASS:** `InvalidPasswordException` did not crash the pipeline (`unhandledException=null`), and 0 Vision LLM calls were made.
  - **FAIL:** Not distinguished from generic corrupt/empty/low-quality PDFs. Produced `ingestionStatus=FAILED_LOW_QUALITY` and `failureReason="No pages extracted from document"` — identical to `06c_zero_byte_empty.pdf`.
- **Raw Extracted Page Text:** `[]` (0 pages).
- **OKF Manifest Output:** Empty (`executiveGist=""`, all collections empty).
- **Root Cause Analysis:**
  1. `PdfBoxDocumentPageExtractor.extractPdfPages()` (line 142) catches `Exception e` generically, logs a warning, sees `startsWithPdfMagic(fileBytes) == true`, and returns `List.of()` — discarding the `InvalidPasswordException` type.
  2. `WorkspaceOrchestratorService` cannot distinguish a password-protected PDF from a zero-byte file or a failed PDF parse because `DocumentPageExtractor.extractPages` only returns `List<ExtractedPage>`, and `IngestionStatus` lacks `FAILED_PASSWORD_PROTECTED`.

---

### 3.3 `06c_zero_byte_empty.pdf` — **PARTIAL**
- **Execution Telemetry:** `ingestionStatus=FAILED_LOW_QUALITY`, `unhandledException=null`, `totalElapsedMs=1` (`extract=0ms`, `index=0ms`), `visionCallCount=0`, `pdfBoxLoadProbe="ZERO_BYTE_INPUT"`.
- **Assertions Passed vs. Failed:**
  - **PASS:** `PdfBoxDocumentPageExtractor.extractPages()` returned `List.of()` at line 75 before invoking `PDDocument.load` or Vision LLM (`0` Vision calls). At HTTP layer, `WorkspaceController.uploadDocument()` line 363 also rejects `file.isEmpty()` with HTTP 400.
  - **PARTIAL / FAIL:** Calling `WorkspaceOrchestratorService.ingestDocument()` directly with 0 bytes still hashes `new byte[0]`, executes the SHA-256 DB cache lookup, calls `pageExtractor` + `qualityGate`, and persists a `FAILED_LOW_QUALITY` record with the ambiguous message `"No pages extracted from document"` instead of short-circuiting early with an explicit empty-file status/reason.
- **Raw Extracted Page Text:** `[]` (0 pages).
- **OKF Manifest Output:** Empty (`executiveGist=""`, all collections empty).
- **Root Cause Analysis:**
  - `WorkspaceOrchestratorService.ingestDocument()` lacks an early guard `if (fileBytes == null || fileBytes.length == 0)` before SHA-256 hashing and cache query, and `IngestionStatus` has no dedicated `FAILED_EMPTY_FILE` / structured validation error.

---

### 3.4 `06d_mixed_with_blank_pages.pdf` — **PARTIAL**
- **Execution Telemetry:** `ingestionStatus=READY`, `unhandledException=null`, `totalElapsedMs=9051` (`extract=3472ms`, `index=5573ms`), `visionCallCount=2` (Page 2: 742 ms / 13,277 bytes -> `[ILLEGIBLE]`; Page 3: 965 ms / 23,010 bytes -> `[ILLEGIBLE]`), `pdfBoxLoadProbe="OK (pages=4, encrypted=false)"`.
- **Assertions Passed vs. Failed:**
  - **PASS:** Pages 1 & 4 extracted cleanly via `PDFBOX` containing all `expected_keywords`: `O.S. NO. 402 / 2025`, `Ananya Deshpande`, `18.02.2026`.
  - **PASS:** Page 3 (faint scanner dust) was NOT transcribed as hallucinated text (`[ILLEGIBLE_SCAN_PAGE_3]`).
  - **FAIL:** Page 2 (blank page with `0` XObjects, `0` text chars) and Page 3 (faint scanner dust) **both triggered unnecessary Vision LLM API calls** (`visionCallCount=2`, 1,707 ms wasted latency + API cost) instead of being skipped locally before Vision OCR.
- **Raw Extracted Page Text:**
  ```text
  Page 1 (source=PDFBOX, illegible=false, len=228):
  CASE BUNDLE INDEX — O.S. NO. 402 / 2025 (PAGE 1 - VALID)
  Plaintiff: Ananya Deshpande | Defendant: Horizon Developers Pvt. Ltd.
  Note: Page 2 is completely blank (0 objects). Page 3 is a scanned blank reverse side with faint dust.

  Page 2 (source=ILLEGIBLE, illegible=true, len=23):
  [ILLEGIBLE_SCAN_PAGE_2]

  Page 3 (source=ILLEGIBLE, illegible=true, len=23):
  [ILLEGIBLE_SCAN_PAGE_3]

  Page 4 (source=PDFBOX, illegible=false, len=227):
  OPERATIVE ORDER — O.S. NO. 402 / 2025 (PAGE 4 - VALID)
  Interim injunction granted restraining alienation of Schedule Property until 18.02.2026.
  Verify pipeline skipped blank Pages 2 and 3 gracefully and extracted Pages 1 and 4.
  ```
- **OKF Manifest Output:**
  ```json
  {
    "executiveGist": "In O.S. No. 402/2025, Ananya Deshpande is the Plaintiff and Horizon Developers Pvt. Ltd. is the Defendant.\nThe operative order grants an interim injunction restraining alienation of the Schedule Property until 18.02.2026.",
    "keyEntities": ["Ananya Deshpande — Plaintiff", "Horizon Developers Pvt. Ltd. — Defendant", "O.S. No. 402/2025", "Schedule Property"],
    "importantDates": ["2025 — Suit number year", "18.02.2026 — Interim injunction effective until"],
    "monetaryAmounts": [],
    "topicPagePins": {
      "case_parties": [1],
      "interim_injunction": [4],
      "restraint_on_alienation": [4],
      "schedule_property": [4],
      "blank_pages": [2, 3]
    }
  }
  ```
- **Root Cause Analysis:**
  1. `PdfBoxDocumentPageExtractor.extractPdfPages()` checks only `OcrQualityGate.evaluateSinglePage()` before calling `ocrPdfPage()`. When `sanitized.isBlank()`, `evaluateSinglePage()` returns `NEEDS_OCR` unconditionally—even when `pdPage` has `xobjs == 0` and no vector drawing operators (Page 2).
  2. After rendering a page image (`pdfRenderer.renderImageWithDPI`), `PdfBoxDocumentPageExtractor.ocrPdfPage()` does NOT perform any local pixel-level blank/dust detection (e.g., dark-pixel ratio / foreground connected-component / luminance variance threshold) before sending the PNG to Gemini Vision (Page 3).

---

### 3.5 `07_handwritten_annotations_court_summons.pdf` — **FAIL**
- **Execution Telemetry:** `ingestionStatus=READY`, `unhandledException=null`, `totalElapsedMs=10878` (`extract=5430ms`, `index=5444ms`), `visionCallCount=1` (4,666 ms, 3,973,221 PNG bytes).
- **Assertions Passed vs. Failed (`expected_handwritten_fields`):**
  - **PASS (5/7):** `"O.S. 918 / 2025"`, `"6,25,000"`, `"774102"`, `"03/12/2025"`, `"तामील"`.
  - **FAIL (2/7):** `"Last chance for WS"` and `"14/01/2026"` are **COMPLETELY MISSING** from both `VISION_LLM` raw text and `okfManifest` / `structuredSummary`. The entire tilted dashed callout box (`Advocate Margin Note: Adjourned at request of Def. counsel. Last chance for WS by 14/01/2026. Cost Rs. 1,000/- imposed. - Initials: R.K. (04/12/25)`) was omitted!
  - **Secondary OKF Defect:** `OpenAiDocumentOkfIndexer` classified this dishonoured-cheque recovery summons as `domain="CIVIL_PROPERTY"` (instead of `BANKING` / `CHEQUE_BOUNCE` / `COMMERCIAL`) and hardcoded `claimant.role=CONSUMER`.
- **Raw Extracted Page Text:**
  ```text
  Page 1 (source=VISION_LLM, illegible=false, len=1165):
  IN THE COURT OF THE SENIOR CIVIL JUDGE, BENGALURU RURAL
  SUMMONS FOR SETTLEMENT OF ISSUES (ORDER V, RULES 1 & 5 CPC)

  Suit No.: O.S. 918 / 2025
  Claim Amount: Rs. 6,25,000/-

  Plaintiff: Smt. Lakshmi Narayanan

  Defendant: Sri. Mohan Rao, Prop. Sai Traders

  WHEREAS the above-named Plaintiff has instituted a suit against you for recovery of

  Rs. 6,25,000/- (Six Lakhs Twenty Five Thousand Only)
  based on Dishonoured Cheque No. 774102 dated 19/08/2025,
  you are hereby summoned to appear in this Court in person or by a pleader
  duly instructed on the 14th day of January 2026 at 11:00 A.M. to
  answer the claim and file your Written Statement.

  Take notice that, in default of your appearance on the day before mentioned,
  the suit will be heard and determined in your absence.

  BAILIFF / PROCESS SERVER ENDORSEMENT (HANDWRITTEN):

  Served personally on Defendant Mohan Rao at Shop No. 14, KR
  Market on 03/12/2025 at 3:15 PM. Copy accepted under signature.
  प्रतिवादी को समन की प्रति व्यक्तिगत रूप से दिनांक 03/12/2025 को तामील की गयी।

  Sd/- M.R. (Received 03/12/25)
  Process Server: K. Swamy (Badge #412)

  COURT SEAL — SENIOR CIVIL JUDGE
  BENGALURU RURAL | ISSUED 28 NOV 2025
  ```
- **OKF Manifest Output:**
  ```json
  {
    "executiveGist": "The Senior Civil Judge, Bengaluru Rural issued a summons in a suit seeking recovery of Rs. 6,25,000 based on a dishonoured cheque.\nThe defendant was personally served on 03/12/2025 and is summoned to appear on 14 January 2026 at 11:00 A.M.",
    "keyEntities": ["Court of the Senior Civil Judge, Bengaluru Rural", "Smt. Lakshmi Narayanan — Plaintiff", "Sri. Mohan Rao — Defendant", "Sai Traders — Proprietorship of Sri. Mohan Rao", "K. Swamy — Process Server, Badge #412"],
    "importantDates": ["19/08/2025 — Dishonoured cheque date", "28 NOV 2025 — Summons issued", "03/12/2025 — Defendant personally served", "14 January 2026 — Court appearance date at 11:00 A.M."],
    "monetaryAmounts": ["Rs. 6,25,000/- — Claim for recovery (Six Lakhs Twenty Five Thousand Only)"],
    "topicPagePins": {
      "summons_for_settlement_of_issues": [1],
      "dishonoured_cheque": [1],
      "claim_amount": [1],
      "personal_service_of_summons": [1],
      "court_appearance": [1]
    }
  }
  ```
- **Root Cause Analysis:**
  1. `SpringAiVisionPageOcrService.VISION_OCR_SYSTEM_PROMPT` instructs *"Transcribe all visible English and Hindi (Devanagari) text on this page image line-by-line"*, without explicitly instructing the VLM to scan **page margins, callout boxes, skewed/rotated handwritten side-notes, interlineations, and arrows**.
  2. `gemini-3.5-flash-lite` skipped the tilted right-margin dashed box (`Advocate Margin Note`) entirely during top-to-bottom line-by-line reading.

---

### 3.6 `08_low_contrast_thermal_india_post_and_passbook.pdf` — **PASS**
- **Execution Telemetry:** `ingestionStatus=READY`, `unhandledException=null`, `totalElapsedMs=16461` (`extract=9069ms`, `index=7388ms`), `visionCallCount=2` (Page 1: 2,650 ms, 1,373,854 bytes; Page 2: 3,975 ms, 2,568,640 bytes).
- **Assertions Passed vs. Failed:**
  - **PASS (Page 1, 4/4):** `"EK948271039IN"`, `"19/11/2025"`, `"41.30"`, `"BENGALURU GPO"`.
  - **PASS (Page 2, 4/4):** `"30918472615"`, `"882104"`, `"1,15,000.00"`, `"3,27,830.50"`, plus full 5-row Markdown passbook table including stamp-overlapped rows (`20,000.00`, `441902`).
  - **Minor Secondary Observations:**
    - Page 1's overlapping purple round postal stamp (`REGISTERED / BENGALURU GPO 19 NOV 2025 / 560001`) was not transcribed separately.
    - In `OpenAiDocumentOkfIndexer`, `extractedFacts.claimant.name` became the literal string `"Not stated"` instead of `null` because `FactDto.claimantName` does not sanitize placeholder strings like `"Not stated"`, `"N/A"`, or `"Unknown"`.
- **Raw Extracted Page Text (Snippet):**
  ```text
  Page 1 (source=VISION_LLM, len=419):
  INDIA POST - SPEED POST (INLAND)
  BENGALURU GPO (560001)
  ... Article No : EK948271039IN | Date/Time : 19/11/2025 14:28:11 ... TOTAL PAID : Rs. 41.30 (CASH)

  Page 2 (source=VISION_LLM, len=712):
  STATE BANK OF INDIA - DOT-MATRIX PASSBOOK EXTRACT (CARBON COPY)
  A/C NO: 30918472615 | NAME: SURESH KUMAR PATIL | BRANCH: JAYANAGAR 4TH BLOCK
  | 08-10-2025 | TO CLG CHQ 882104 SHREE TRADERS | 882104 | 1,15,000.00 | | 3,03,420.50 |
  ...
  | 29-10-2025 | TO CHQ RETURN CHARGES + GST | - | 590.00 | | 3,27,830.50 |
  ```
- **OKF Manifest Output:**
  ```json
  {
    "executiveGist": "Page 1 records an India Post Speed Post mailing from Adv. Rajiv Menon in Bengaluru to M/s Apex Infra in Chennai on 19/11/2025, with Rs. 41.30 paid.\nPage 2 is an SBI passbook extract for Suresh Kumar Patil, showing transactions dated 02-10-2025 through 29-10-2025, including a Rs. 590 cheque-return charge.",
    "keyEntities": ["India Post — Speed Post (Inland)", "Bengaluru GPO", "M/s Apex Infra — addressee", "State Bank of India (SBI)", "SBI Jayanagar 4th Block Branch", "Karnataka Housing", "Shree Traders"],
    "importantDates": ["19/11/2025 14:28:11 — Speed Post receipt date/time", "02-10-2025 — NEFT deposit entry", "08-10-2025 — Shree Traders cheque withdrawal entry", "15-10-2025 — ATM cash withdrawal entry", "22-10-2025 — Rental receipt cheque deposit entry", "29-10-2025 — Cheque return charges entry"],
    "monetaryAmounts": ["INR 35.00 — Postage", "INR 3.15 — CGST", "INR 3.15 — SGST", "INR 41.30 — Total Speed Post payment", "INR 2,50,000.00 — NEFT deposit", "INR 1,15,000.00 — Cheque withdrawal to Shree Traders", "INR 20,000.00 — ATM cash withdrawal", "INR 45,000.00 — Rental receipt cheque deposit", "INR 590.00 — Cheque return charges plus GST"],
    "topicPagePins": {
      "speed_post_receipt": [1],
      "postal_charges": [1],
      "bank_passbook_extract": [2],
      "bank_transactions": [2],
      "cheque_return_charges": [2]
    }
  }
  ```

---

### 3.7 `09_mixed_orientation_0_90_180_deg.pdf` — **FAIL**
- **Execution Telemetry:** `ingestionStatus=READY`, `unhandledException=null`, `totalElapsedMs=16809` (`extract=10731ms`, `index=6072ms`), `visionCallCount=3` (P1: 2,895 ms; P2: 3,145 ms; P3: 2,306 ms).
- **Assertions Passed vs. Failed (`expected_markers`):**
  - **PASS (3/5):** `"LN/2025/7721"`, `"INV-2025-309"`, `"12,50,000"` (Page 1 `0°` and Page 2 `90° CW` transcribed cleanly).
  - **FAIL (2/5):** `"Kavitha Menon"` and `"KAR/2291/2014"` are **COMPLETELY MISSING**.
  - **FAIL (Page 3 180° inverted loss):** Vision OCR returned ONLY the 37-character string `"[ORIENTATION_PAGE_3_INVERTED_180_DEG]"`! The entire upside-down body (`VERIFICATION & COUNSEL SIGNATURE — PAGE 3`, `18% p.a. interest`, `15 days`, `Commercial Courts Act, 2015`, `Advocate Kavitha Menon`, `Enrolment No. KAR/2291/2014`, `No. 24, Infantry Road, Bengaluru - 560001`) was dropped.
  - **FAIL (Quality Gate false negative):** `OcrQualityGate.evaluate()` marked Page 3 `illegible=false` because `"[ORIENTATION_PAGE_3_INVERTED_180_DEG]"` contains 31 alphanumeric characters (`>= MIN_READABLE_CHARS_PER_PAGE = 20`).
- **Raw Extracted Page Text:**
  ```text
  Page 1 (source=VISION_LLM, illegible=false, len=470):
  LEGAL DEMAND NOTICE — PAGE 1 (UPRIGHT 0°)
  Notice Reference: LN/2025/7721 | Date: 10.11.2025 ... Rs. 12,50,000/- ...
  Orientation Verification Marker: [ORIENTATION_PAGE_1_PORTRAIT_0_DEG]

  Page 2 (source=VISION_LLM, illegible=false, len=482):
  Orientation Verification Marker: [ORIENTATION_PAGE_2_ROTATED_90_DEG]
  SCHEDULE OF UNPAID INVOICES - PAGE 2 (ROTATED 90° CW)
  | INV-2025-309 | 12.08.2025 | Bengaluru to Mumbai | 11.09.2025 | 7,50,000.00 |
  | INV-2025-318 | 28.08.2025 | Bengaluru to Chennai | 27.09.2025 | 5,00,000.00 |

  Page 3 (source=VISION_LLM, illegible=false, len=37):
  [ORIENTATION_PAGE_3_INVERTED_180_DEG]
  ```
- **OKF Manifest Output:**
  ```json
  {
    "executiveGist": "M/s Cauvery Freight Carriers demands payment from M/s Orion Logistics India Pvt. Ltd. of overdue transport-invoice principal totaling Rs. 12,50,000.\nThe notice is dated 10.11.2025; its invoice schedule lists two unpaid invoices for Bengaluru–Mumbai and Bengaluru–Chennai routes.",
    "keyEntities": ["M/s Cauvery Freight Carriers — Claimant / creditor", "M/s Orion Logistics India Pvt. Ltd. — Notice recipient / debtor", "Peenya, Bengaluru - 560058 — Recipient address"],
    "importantDates": ["10.11.2025 — Legal demand notice date", "12.08.2025 — Invoice INV-2025-309 date", "11.09.2025 — Due date for invoice INV-2025-309", "28.08.2025 — Invoice INV-2025-318 date", "27.09.2025 — Due date for invoice INV-2025-318"],
    "monetaryAmounts": ["INR 12,50,000 — Total overdue principal demanded", "INR 7,50,000 — Invoice INV-2025-309", "INR 5,00,000 — Invoice INV-2025-318"],
    "topicPagePins": {
      "legal_demand_notice": [1],
      "unpaid_transport_invoices": [2],
      "overdue_principal_claim": [1, 2]
    }
  }
  ```
- **Root Cause Analysis:**
  1. Probe inspection confirmed all 3 pages have PDF `/Rotate = 0` (`rot=0, xobjs=1`); the 90° and 180° rotations are **baked into the scanned page raster**, not PDF metadata.
  2. Neither `PdfBoxDocumentPageExtractor` nor `SpringAiVisionPageOcrService` performs orientation detection/auto-rotation or retries a sparse Vision OCR response (`len < ~80` chars on a full-page image) at `180°` / `90°` / `270°`.
  3. `gemini-3.5-flash-lite` failed to read the inverted 180° body text and returned only the marker tag.

---

### 3.8 `10_strikethrough_redacted_amended_agreement.pdf` — **PARTIAL**
- **Execution Telemetry:** `ingestionStatus=READY`, `unhandledException=null`, `totalElapsedMs=10713` (`extract=4224ms`, `index=6485ms`), `visionCallCount=1` (3,423 ms, 3,021,822 PNG bytes).
- **Assertions Passed vs. Failed:**
  - **PASS (Vision OCR active vs. struck-out):** Vision OCR tagged all 4 clauses accurately using `<del>...</del>` and `<ins>...</ins>`: `48 (forty-eight) months`, `Rs. 1,45,000/-`, `7th`, `Rs. 12,00,000/-`.
  - **PASS (Redaction anti-hallucination):** Zero fabricated Aadhaar, PAN, or Bank Account numbers. Vision OCR emitted `[████████████████]` / `[█████████]` / `[██████████████████████████]` (though not normalized to `[REDACTED]`).
  - **PASS (`structuredSummary`):** `financialAndReliefFigures` lists only the active amended values (`Rs. 1,45,000`, `7th`, `Rs. 12,00,000`).
  - **FAIL (`okfManifest.monetaryAmounts` leakage):** `monetaryAmounts` STILL includes the superseded struck-out values (`"Rs. 1,20,000 per month — Struck-out monthly rent, superseded"` and `"Rs. 10,00,000 — Struck-out security deposit, superseded"`).
- **Raw Extracted Page Text (Snippet):**
  ```text
  Page 1 (source=VISION_LLM, illegible=false, len=1641):
  Clause 2 (Lease Term): ... lock-in period of <del>36 (thirty-six) months</del> <ins>48 (forty-eight) months [Initials: A.K. / R.S.]</ins> commencing from 01.10.2025.
  Clause 3 (Monthly Rent & Due Date): ... monthly rent of <del>Rs. 1,20,000/-</del> <ins>Rs. 1,45,000/- (Rupees One Lakh Forty-Five Thousand Only) [A.K. / R.S.]</ins> on or before the <del>15th</del> <ins>7th</ins> <ins>[A.K. / R.S.]</ins> ...
  Clause 4 (Security Deposit): ... <del>Rs. 10,00,000/-</del> <ins>Rs. 12,00,000/- [A.K. / R.S.]</ins> vide RTGS UTR No. HDFCR52025092900412.
  1. Lessor Aadhaar Number : [████████████████] (Redacted under privacy directive)
  2. Lessor Personal PAN : [█████████] (Redacted)
  3. Lessor Personal Bank A/c : [██████████████████████████] (IFSC: HDFC0000184 — Branch visible)
  ```
- **OKF Manifest Output:**
  ```json
  {
    "executiveGist": "Amended commercial lease deed executed on 01.10.2025 for Unit 4B, Indiranagar 100 Feet Road, Bengaluru, between Ashok Kulkarni and Zenith Cloud Technologies Pvt. Ltd.\nHandwritten amendments set a 48-month lock-in, monthly rent of Rs. 1,45,000 due by the 7th, and a refundable Rs. 12,00,000 security deposit; superseded values are also recorded.",
    "keyEntities": ["Mr. Ashok Kulkarni — Lessor", "M/s Zenith Cloud Technologies Pvt. Ltd. — Lessee", "Mr. Rohan Sen — Lessee’s authorised signatory / CFO", "HDFC — Bank identified by RTGS UTR and IFSC details", "Unit 4B, Indiranagar 100 Feet Road, Bengaluru — Leased premises"],
    "importantDates": ["01.10.2025 — Date of execution and commencement of lease term", "01.10.2025 — Lease term commences", "01.10.2025 — Date indicated within RTGS UTR HDFCR52025092900412"],
    "monetaryAmounts": [
      "Rs. 1,45,000 per month — Amended monthly rent",
      "Rs. 1,20,000 per month — Struck-out monthly rent, superseded",
      "Rs. 12,00,000 — Amended interest-free refundable security deposit",
      "Rs. 10,00,000 — Struck-out security deposit, superseded",
      "5% annual escalation — Rent escalation"
    ],
    "topicPagePins": {
      "lease_parties": [1],
      "lease_premises": [1],
      "lease_term_amendment": [1],
      "rent_amendment": [1],
      "security_deposit_amendment": [1],
      "payment_reference": [1],
      "party_kyc_and_bank_details": [1]
    }
  }
  ```
- **Root Cause Analysis:**
  1. `OpenAiDocumentOkfIndexer.buildBilingualSystemPrompt()` contains **no instruction** to exclude `<del>...</del>` / struck-through / superseded values from `monetaryAmounts` (and `importantDates` / `extractedFacts`), nor to privilege `<ins>...</ins>` / initialed handwritten amendments as active contract terms.
  2. `SpringAiVisionPageOcrService.VISION_OCR_SYSTEM_PROMPT` lacks an explicit `[REDACTED]` token instruction for blacked-out PII bars (it emitted Unicode block characters `[████]` instead of `[REDACTED]`).

---

### 3.9 `11_regional_kannada_tamil_marathi_english_codemix.pdf` — **PARTIAL**
- **Execution Telemetry:** `ingestionStatus=READY`, `unhandledException=null`, `totalElapsedMs=19880` (`extract=11271ms`, `index=8604ms`), `visionCallCount=3` (P1: 3,205 ms; P2: 2,996 ms; P3: 2,957 ms).
- **Assertions Passed vs. Failed:**
  - **Page 1 (Kannada + English):**
    - **PASS (3/4):** `"18422 / 2025"`, `"142/2"`, `"ಬಸವರಾಜ ಪಾಟೀಲ್"`.
    - **FAIL (1/4):** Expected `"ಕರ್ನಾಟಕ ಉಚ್ಚ ನ್ಯಾಯಾಲಯ"`, OCR output `"ಕರ್ನಾಟಕ ಉಚ್ಛ ನ್ಯಾಯಾಲಯ"` (substituted aspirated `ಛ` U+0C9B for `ಚ` U+0C9A in `ಉಚ್ಚ`).
  - **Page 2 (Tamil + English):**
    - **PASS (4/4):** `"சென்னை உயர் நீதிமன்றம்"`, `"4819 / 2025"`, `"84,50,000"`, `"வேளச்சேரி"`.
  - **Page 3 (Marathi + English):**
    - **PASS (4/4):** `"मुंबई उच्च न्यायालय"`, `"912 / 2025"`, `"218/A"`, `"हिंजवडी"`.
  - **OKF Manifest Entity Extraction:**
    - **FAIL:** `okfManifest.keyEntities` dropped **all** Kannada, Tamil, and Marathi native-script court, party, and locality names (`ಬಸವರಾಜ ಪಾಟೀಲ್`, `ಯಲಹಂಕ`, `வேளச்சேரி`, `हिंजवडी`, `देशमुख लँड होल्डिंग्ज`), keeping only English transliterations.
  - **`CaseDocumentOkfRetriever` Regional Query Diagnostics:**
    - Query 1 (`"ಕರ್ನಾಟಕ ಉಚ್ಚ ನ್ಯಾಯಾಲಯ 18422 ಬಸವರಾಜ ಪಾಟೀಲ್"`): retrieved `[1]` (PASS on page, though `ಉಚ್ಚ` did not match `ಉಚ್ಛ`).
    - Query 2 (`"சென்னை உயர் நீதிமன்றம் 4819 84,50,000 வேளச்சேரி"`): **BUG** — tokenized `84,50,000` into `["000"]` (dropping `84` and `50`), prioritized `"000"` over `"வேளச்சேரி"` under `MAX_DEEP_SEARCH_TOKENS = 3`, and retrieved **`[2, 1]`** (polluted with Page 1!).
    - Query 3 (`"मुंबई उच्च न्यायालय 912 218/A हिंजवडी"`): split `218/A` into `["218"]` (dropping `a`), retrieved `[3]`.
    - Single-term queries (`"ಬಸವರಾಜ ಪಾಟೀಲ್"`, `"வேளச்சேரி"`, `"हिंजवडी"`): retrieved `[1]`, `[2]`, `[3]`.
- **OKF Manifest Output:**
  ```json
  {
    "executiveGist": "The pages contain three distinct interim directions concerning land: status quo in a Karnataka revenue-record writ, recording an interim attachment in a Madras registration extract, and restraint on third-party rights in a Maharashtra arbitration petition.\nThe orders preserve property or revenue positions pending related proceedings; no final determination of the underlying disputes is shown.",
    "keyEntities": ["High Court of Karnataka at Bengaluru", "High Court of Judicature at Madras", "High Court of Judicature at Bombay", "Sri. Basavaraj Patil — Petitioner", "The Tahsildar, Bengaluru North Taluk & Ors. — Respondents", "Assistant Commissioner — authority hearing R.A. No. 219/2025", "Sub-Registrar Office, Velachery, Chennai", "M. Karthikeyan — Vendor", "Smt. Priya Sundaram — Purchaser", "M/s Sahyadri Infra Ventures Pvt. Ltd. — Petitioner", "Deshmukh Land Holdings LLP — Respondent"],
    "importantDates": ["11.03.2023 — Joint Development Agreement date"],
    "monetaryAmounts": ["Rs. 84,50,000/- — Sale consideration, Plot No. 27, Velachery", "Rs. 5,91,500/- — Stamp duty (7%)"],
    "topicPagePins": {
      "mutation_entry_challenge": [1],
      "status_quo_order": [1],
      "revenue_records": [1],
      "property_registration_extract": [2],
      "interim_attachment": [2],
      "encumbrance_certificate_direction": [2],
      "joint_development_agreement": [3],
      "section_9_arbitration_relief": [3],
      "restraint_on_third_party_rights": [3]
    }
  }
  ```
- **Root Cause Analysis:**
  1. `SpringAiVisionPageOcrService.VISION_OCR_SYSTEM_PROMPT` mentions only English and Hindi (Devanagari) — no explicit directive for Kannada, Tamil, Marathi, Telugu, Malayalam, Gujarati, Bengali, etc., which increases character-level slips like `ಉಚ್ಚ` -> `ಉಚ್ಛ`.
  2. `OpenAiDocumentOkfIndexer.buildBilingualSystemPrompt()` instructs *"Preserve original Devanagari entity names..."* and omits all other Indian regional scripts, causing the indexer LLM to strip Kannada/Tamil/Marathi native-script names from `okfManifest.keyEntities`.
  3. `CaseDocumentOkfRetriever`:
     - `tokenizeBilingualQuery()` splits on `[^\\p{L}\\p{M}\\p{N}]+`, which breaks Indian comma-formatted amounts (`84,50,000` -> `000`) and alphanumeric survey/case identifiers (`218/A` -> `218`, `18422/2025`).
     - Line 143 (`if (metaScore > 0)`) unconditionally pins **Page 1** (`docId:1`) whenever any `keyEntities`/`monetaryAmounts`/`importantDates` token matches, even when that metadata comes from Page 2 (`84,50,000` -> `000` matched `Rs. 84,50,000/-` and polluted the Tamil query with Page 1!).
  4. `OcrQualityGate`: Probe verification on `"ಕರ್ನಾಟಕ ಉಚ್ಚ ನ್ಯಾಯಾಲಯ சென்னை உயர் நீதிமன்றம் मुंबई उच्च न्यायालय"` showed `56` non-whitespace chars = `36` `Character.isLetterOrDigit` + `20` combining marks (`\p{M}`, 35.7%). Both `evaluateSinglePage()` and `evaluate()` count combining vowel signs/virama (`\p{M}`) as non-alphanumeric symbols instead of letters, artificially depressing alphanumeric ratio on digital/OCR Indic text.

---

## 4. Prioritized Engineering Fix Plan (Grouped by File & Severity)

### P0 — Critical (Data Loss, Silent Misclassification, Security/Validation)

1. **`PdfBoxDocumentPageExtractor.java`**
   - **P0.1 Distinguish Encrypted, Empty, and Corrupted PDFs:** Stop swallowing `InvalidPasswordException` and structural `IOException` into generic `List.of()`. Introduce a structured extraction result or typed exception (e.g., `PdfPasswordProtectedException`, `PdfCorruptedException`) caught cleanly in `WorkspaceOrchestratorService`.
   - **P0.2 Strict Corrupted/Truncated PDF Detection:** Before/after `PDDocument.load()`, validate `%PDF-` header, `%%EOF` trailer presence (in trailing bytes), and detect hollow/broken pages (`totalPages == 0` or all pages `hasContents == false && xobjs == 0 && text.isBlank()` without calling Vision OCR). Prevents wasting 2.6s Vision API calls on corrupt payloads like `06a`.
   - **P0.3 180° / 90° / 270° Orientation Detection & Retry:** Respect PDF `PDPage.getRotation()`, and when a scanned page image yields suspiciously sparse Vision output (e.g., `< 80` chars or single-line bracket marker on a non-blank page image, as on `09` Page 3), rotate the rendered `BufferedImage` (`180°`, then `90°`/`270°` if needed) and re-OCR, keeping the highest-yield legible transcription.

2. **`SpringAiVisionPageOcrService.java`**
   - **P0.4 Update `VISION_OCR_SYSTEM_PROMPT` for Margins, Orientation, Redactions, Strikethroughs & Pan-Indian Scripts:**
     - Explicitly require scanning **page margins, callout boxes, skewed/rotated handwritten notes, arrows, and rubber stamps** (fixes `07` missed Advocate Margin Note).
     - Explicitly cover **all Indian regional scripts** (Devanagari/Hindi/Marathi, Kannada, Tamil, Telugu, Malayalam, Gujarati, Bengali, etc.) with strict orthographic fidelity (fixes `11` `ಉಚ್ಚ` vs `ಉಚ್ಛ`).
     - Standardize **blacked-out PII redactions** to output `[REDACTED]` (and never guess/infer hidden digits) and **strikethroughs vs. handwritten amendments** as `<del>...</del>` / `<ins>...</ins>` (fixes `10`).
     - Support rotated/upside-down text warning or trigger orientation retry via `PdfBoxDocumentPageExtractor` (fixes `09`).
   - **P0.5 Evaluate Vision Model / DPI:** Test `OCR_RENDER_DPI` (`200–225f` vs `175f`) and/or fallback from `gemini-3.5-flash-lite` to `gemini-2.5-flash` on pages with dense handwritten callout boxes if prompt tuning alone does not recover `07` margin notes at 100%.

3. **`WorkspaceOrchestratorService.java` + `IngestionStatus.java` + `WorkspaceDocumentDTO.java`**
   - **P0.6 Early Zero-Byte Rejection & Structured Failure Statuses:** Add `FAILED_CORRUPTED`, `FAILED_PASSWORD_PROTECTED`, and `FAILED_EMPTY_FILE` (or equivalent structured status/reason codes) to `IngestionStatus`. Short-circuit `fileBytes == null || fileBytes.length == 0` in `ingestDocument()` *before* SHA-256 hashing and DB cache lookup.
   - **P0.7 Expose `failureReason` in `WorkspaceDocumentDTO`:** Add `failureReason` to `WorkspaceDocumentDTO` so API consumers can distinguish `FAILED_PASSWORD_PROTECTED` vs `FAILED_CORRUPTED` vs `FAILED_LOW_QUALITY`.

### P1 — High (Wasted Cost, OKF Fact Leakage, Quality Gate Accuracy)

4. **`PdfBoxDocumentPageExtractor.java` & `OcrQualityGate.java`**
   - **P1.1 Zero-Cost Blank & Dust-Only Page Filtering:**
     - In `PdfBoxDocumentPageExtractor`: skip Vision OCR immediately for vector-empty PDF pages (`!pdPage.hasContents()` or `xobjs == 0 && no text && no path ops`, e.g. `06d` Page 2).
     - Before calling `pageOcrProvider.transcribePageImage()`, compute a fast local **foreground ink-density / connected-region check** on the rendered `BufferedImage` (e.g., `< 0.15%` non-white pixels and low local variance -> faint scanner dust like `06d` Page 3) and mark directly as `[ILLEGIBLE_SCAN_PAGE_X]` / blank without spending Vision LLM tokens.
   - **P1.2 Fix Indic Combining Mark (`\p{M}`) Counting in `OcrQualityGate`:** Treat `Character.NON_SPACING_MARK` and `Character.COMBINING_SPACING_MARK` (`Character.isLetterOrDigit(c) || isCombiningMark(c)`) as valid script characters in `evaluateSinglePage()` and `evaluate()` so Kannada/Tamil/Hindi/Marathi pages are not penalized by 35%+ matra/virama counts.
   - **P1.3 Detect Truncated/Failed Partial Vision Outputs:** Raise or refine sparse-page checks when a full-page raster image returns only a short bracketed marker (`[ORIENTATION_PAGE_3_INVERTED_180_DEG]`) so it triggers orientation retry or is flagged instead of silently passing as complete.

5. **`OpenAiDocumentOkfIndexer.java`**
   - **P1.4 Strikethrough / Amendment Prioritization Rules:** Add explicit prompt rules instructing the indexer to treat `<del>...</del>` / struck-through values as **superseded** and **exclude** them from active `monetaryAmounts`, `importantDates`, `financialAndReliefFigures`, and `extractedFacts` (or move only if explicitly tracking historical edits in `chronologyOfEvents`), prioritizing `<ins>...</ins>` / initialed amendments (fixes `10`).
   - **P1.5 Redaction Safety Rule:** Instruct the indexer never to infer or fabricate numbers for `[REDACTED]` / `[████]` / `[ILLEGIBLE]` PII fields.
   - **P1.6 Pan-Indian Script Entity Preservation:** Update `buildBilingualSystemPrompt()` from Hindi-only to **all Indian regional scripts** (Kannada, Tamil, Marathi, Telugu, etc.), requiring `keyEntities` to retain original Unicode script names alongside English transliteration (fixes `11`).
   - **P1.7 Sanitize Placeholder Strings & Legal Domain Mapping:** Filter out LLM placeholder strings (`"Not stated"`, `"N/A"`, `"Unknown"`, `"None"`) in `FactDto` merging (fixes `08`), and improve domain/party-role guidance so Negotiable Instruments / Cheque Bounce summons (`07`) and non-dispute contracts (`10`) are not forced into `CIVIL_PROPERTY` / `CONSUMER`.

### P2 — Medium (Retrieval Precision)

6. **`CaseDocumentOkfRetriever.java`**
   - **P2.1 Preserve Compound Numeric/Alphanumeric Tokens:** Stop splitting comma-formatted Indian currency (`84,50,000`) and slash-delimited identifiers (`218/A`, `4819/2025`) into fragments like `"000"` inside `tokenizeBilingualQuery()`. Normalize/strip grouping commas inside digits or match compound IDs cleanly.
   - **P2.2 Fix Unconditional Page 1 Pinning on `metaScore`:** Line 143 currently adds `metaScore` to `docId + ":1"` whenever `keyEntities`/`monetaryAmounts`/`importantDates` match, causing Page 2 matches (like `84,50,000` in Fixture `11`) to boost and return Page 1. Only boost Page 1 if no deeper page match exists or link manifest items to their pinned pages.
   - **P2.3 Avoid Dropping Regional Place/Entity Tokens Under `MAX_DEEP_SEARCH_TOKENS`:** Ensure non-ASCII regional terms are not crowded out by split numeric fragments (`"000"`).
