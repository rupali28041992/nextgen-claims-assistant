# NextGen Claims Assistant — High Level Design (HLD)

## 1. Purpose

This document describes the high-level architecture for the NextGen Claims Assistant: an AI-assisted, agentic layer added on top of an Angular claims portal, backed by Spring Boot, Temporal (workflow orchestration), GoRules (decision/rules engine), and MongoDB (claim read-model + document storage).

## 2. Business Context

Traditional claims portals use a static questionnaire — every customer answers every question and uploads every document regardless of relevance. This leads to:

- Long, generic forms customers abandon or fill incorrectly.
- Incomplete or wrong document submissions.
- High manual review effort by claims-ops to fix avoidable gaps.

NextGen Claims Assistant makes the journey adaptive: only the claim type's relevant questions and documents are requested, documents are checked before submission, and the customer sees a readiness score before they can submit.

## 3. Goals

- Understand a free-text claim description and suggest a claim type + reason.
- Ask only the questions relevant to that claim type.
- Recommend only the documents relevant to that claim type (and to specific answers).
- Validate uploaded documents for type, size, and basic content sanity.
- Compute a claim readiness score with actionable suggestions before submission.
- Let claims-ops update classification/question/document/validation rules without a code deployment.
- Support claim sessions that are started, paused, and resumed over multiple days without losing state.

## 4. Non-Goals

- This is **not a chatbot**. There is no open-ended conversational interface; the portal remains a structured, screen-based UI (forms, dropdowns, upload widgets).
- No LLM / generative AI is used anywhere in this design. There is no subscription to any LLM API and no locally-hosted LLM. "AI" here means deterministic rule-based decisioning (GoRules decision models) plus optional classical text/document heuristics (keyword scoring, OCR) — not natural-language generation or open-ended reasoning.
- Integration with a downstream system of record (e.g., a policy/claims core system) is out of scope for this version; the design only produces a completed, validated claim session ready to be handed off.

## 5. Guiding Principle: "Agents" Without an LLM

Each of the six agents named in the business overview is implemented as a **Temporal Activity that evaluates a GoRules decision model**, not as a call to a language model. An agent, in this design, is:

> A bounded unit with a fixed input schema, a fixed output schema, and a decision engine (a rules graph) in between — invoked once per claim-journey step, by an orchestrating workflow, not autonomously.

This keeps the "AI agent" vocabulary from the business overview while remaining fully deterministic, explainable, auditable, and free to operate (no per-call cost, no external network dependency).

## 6. High-Level Architecture (Component Boxes)

```
┌──────────────────────┐
│   ANGULAR PORTAL      │
│   (describe →         │
│    questions →         │
│    documents →         │
│    review/submit)      │
└──────────┬────────────┘
           │  REST / JSON over HTTP
           ▼
┌──────────────────────────────────────────────────────────────┐
│                  SPRING BOOT APPLICATION                       │
│                                                                  │
│  ┌────────────────────┐        ┌───────────────────────────┐   │
│  │  Claim REST         │        │  Temporal Worker            │  │
│  │  Controller          │───────▶│  - hosts ClaimSubmission-   │  │
│  │  - translates HTTP   │        │    Workflow                  │  │
│  │    calls into        │        │  - hosts the 6 Activities   │  │
│  │    workflow start/   │        │    (one per agent)           │  │
│  │    update/query calls│        └─────────────┬─────────────┘  │
│  └────────────────────┘                        │                │
│                                                  │                │
│                        ┌─────────────────────────┴───────┐        │
│                        ▼                                  ▼        │
│              ┌───────────────────┐             ┌───────────────┐  │
│              │  GoRulesClient      │             │  MongoDB       │  │
│              │  (REST caller)       │             │  Repository     │  │
│              └─────────┬──────────┘             └───────┬───────┘  │
└────────────────────────┼────────────────────────────────┼──────────┘
                          │  HTTPS                          │
                          ▼                                  ▼
        ┌───────────────────────────────┐     ┌───────────────────────────┐
        │   TEMPORAL SERVER              │     │   MONGODB                   │
        │   (self-hosted)                 │     │   - claims (read-model)      │
        │   - durable workflow state       │     │   - GridFS (uploaded files)  │
        │   - retries, timers, history      │     └───────────────────────────┘
        └───────────────────────────────┘
                          ▲
                          │ schedules activity tasks to
                          │ whichever Worker is polling
                          │
        ┌───────────────────────────────┐
        │   GORULES SERVER                │
        │   (self-hosted BRMS)             │
        │                                    │
        │  [intent-decision]                 │
        │  [classification-decision]         │
        │  [question-decision]               │
        │  [document-decision]               │
        │  [validation-decision]             │
        │  [recommendation-decision]         │
        └───────────────────────────────┘
```

**Component roles:**

| Component | Role |
|---|---|
| Angular Portal | Structured multi-screen UI: describe issue, dynamic questions, document upload, review/submit. No chat UI. |
| Spring Boot — REST Controller | Thin layer: turns each HTTP call into a Temporal workflow start/update call, and returns the result as JSON. |
| Spring Boot — Temporal Worker | Runs inside the same process as the REST Controller. Hosts the `ClaimSubmissionWorkflow` and the six Activity implementations (one per agent). |
| GoRulesClient | Plain REST client inside the Spring Boot app. GoRules has no official Java/JVM SDK, so decisions are evaluated by calling the GoRules server's REST API directly — see `02-technical-design.md` §4/§6 for the exact contract and verification note. |
| Temporal Server | Separate self-hosted process. Owns durable workflow orchestration: sequencing, retries, timers, and the ability to resume a claim session after the backend restarts or the customer returns days later. |
| GoRules Server | Separate self-hosted process. Evaluates versioned, business-editable decision models (JDM) for intent, classification, question selection, document requirements, validation, and recommendation. |
| MongoDB | **Read-model only** (not the orchestration source of truth — see §9). Stores a snapshot of each claim (description, answers, document metadata, scores, status) for reporting/support, plus uploaded file bytes via GridFS. |

## 7. The Six Agents (Mapped to Architecture)

| Agent | Trigger (portal screen) | Implemented as | Decision source |
|---|---|---|---|
| Intent Agent | After free-text description submitted | Temporal Activity | GoRules model: urgency/intent keyword rules |
| Claim Classification Agent | Same screen, after Intent Agent | Temporal Activity | GoRules model: claim-type scoring rules |
| Question Agent | Entering dynamic question screen | Temporal Activity | GoRules model: claim-type → question set |
| Document Agent | Entering document upload screen | Temporal Activity | GoRules model: claim-type (+ answers) → required documents |
| Validation Agent | After each document upload | Temporal Activity | GoRules model + file/content checks (type, size, optional OCR text pattern match) |
| Recommendation Agent | Review screen | Temporal Activity | GoRules model: readiness scoring + suggestions |

## 8. Claim Journey — End-to-End Flow (Boxes, Step by Step)

Each step below is one Temporal **Update** — a synchronous request/response call that (unlike a Query) is allowed to invoke Activities. This matters because every one of the six agents needs to call GoRules, which is only possible from an Update or the main workflow method, not a read-only Query.

```
STEP 1 — Describe

┌──────────┐  POST /claims/{id}/describe   ┌────────────┐  Update: describe(text)   ┌────────────────────┐
│ Angular   │ ─────────────────────────────▶│ Controller  │ ─────────────────────────▶│ ClaimSubmission-      │
│ (screen 1)│                                │             │                            │ Workflow                │
└──────────┘                                └────────────┘                            │  1. runIntentAgent()     │
                                                                                        │  2. runClassificationAgent()
                                                                                        └─────────┬──────────────┘
                                                                                                    │ each calls
                                                                                                    ▼
                                                                                        ┌─────────────────────┐
                                                                                        │ GoRulesClient         │
                                                                                        │ → intent-decision      │
                                                                                        │ → classification-      │
                                                                                        │   decision              │
                                                                                        └─────────────────────┘
                                        result flows back:  GoRules → Activity → Workflow → Update response → Controller → Angular
                                        Angular shows a pre-filled (editable) claim type + confidence.


STEP 2 — Confirm claim type
Angular → Controller → Update: confirmClaimType(type)  →  stored on the workflow, no GoRules call.


STEP 3 — Dynamic questions

┌──────────┐  GET /claims/{id}/questions   ┌────────────┐  Update: getQuestions()   ┌───────────────────┐
│ Angular   │ ─────────────────────────────▶│ Controller  │ ─────────────────────────▶│ runQuestionAgent()  │──▶ GoRules
│ (screen 2)│ ◀─────────────────────────────│             │◀───────────────────────────│ question-decision     │
└──────────┘   dynamic field list            └────────────┘                            └───────────────────┘
Angular renders these fields as a normal reactive form — different claim types get different fields.


STEP 4 — Submit answers
Angular → Controller → Update: submitAnswers(map)  →  stored on the workflow, no GoRules call.


STEP 5 — Required documents

┌──────────┐  GET /claims/{id}/required-   ┌────────────┐  Update:                   ┌────────────────────┐
│ Angular   │  documents                    │ Controller  │  getRequiredDocuments()   │ runDocumentAgent()   │──▶ GoRules
│ (screen 3)│ ─────────────────────────────▶│             │ ─────────────────────────▶│ document-decision      │
└──────────┘ ◀─────────────────────────────└────────────┘                            └────────────────────┘
Angular renders one upload slot per required document type.


STEP 6 — Upload each document

┌──────────┐  1. file bytes                ┌───────────────────────┐
│ Angular   │ ──────────────────────────────▶│ DocumentStorageService  │──▶ MongoDB GridFS (returns fileRef)
└──────────┘                                 └───────────────────────┘
     │  2. POST /claims/{id}/documents
     │     (docType + fileRef + metadata ONLY — never raw bytes)
     ▼
┌────────────┐  Update: uploadDocument(...)   ┌───────────────────┐
│ Controller  │ ───────────────────────────────▶│ runValidationAgent() │──▶ GoRules validation-decision
└────────────┘ ◀───────────────────────────────└───────────────────┘
Angular shows inline valid/invalid status + issues per document.
Raw file bytes never cross into Temporal — only the GridFS reference does (Temporal
persists all Update inputs in its event history, which is not designed to carry
large binary payloads).


STEP 7 — Review & readiness

┌──────────┐  GET /claims/{id}/readiness   ┌────────────┐  Update:                    ┌─────────────────────┐
│ Angular   │ ─────────────────────────────▶│ Controller  │  getReadiness()             │ runRecommendationAgent()│──▶ GoRules
│ (screen 4)│ ◀─────────────────────────────│             │ ────────────────────────────│ recommendation-decision  │
└──────────┘  score + missingItems +        └────────────┘                             └─────────────────────┘
              suggestions
Submit button enabled only once readinessScore crosses the configured threshold (0.7).


STEP 8 — Submit
Angular → Controller → Update: submit()  →  workflow status = SUBMITTED, workflow execution ends.
```

## 9. Why Temporal

- Claim sessions are naturally **long-lived and interruptible** — a customer may start a claim, upload one document, and return two days later. Temporal workflows persist this state durably without custom "resume" logic in application code.
- **Temporal is the source of truth for an in-flight claim**, not MongoDB. The workflow's in-memory fields (claim type, answers, documents, score) survive backend restarts because Temporal replays its own event history — MongoDB is written to after each step purely as a read-model for reporting/support tooling, not something the portal reads from directly while a claim is in progress.
- Built-in **retry policies** for activities that can transiently fail (e.g., a GoRules call timing out, a MongoDB write).
- Built-in **timers** for future features such as reminder notifications if a claim stalls (e.g., "no upload in 48 hours").
- **Visibility**: Temporal Web UI shows exactly which step each in-flight claim is at — useful for claims-ops support, not just engineering.
- Free to self-host, no subscription required.

## 10. Why GoRules

- All classification, question-selection, document-requirement, validation, and recommendation logic is expressed as **JDM decision models** (decision tables/graphs), authored visually in the GoRules editor, rather than hardcoded Java `if/else` chains.
- Business/claims-ops users can edit these decision models (e.g., add a new claim type, change required documents, adjust confidence thresholds) using the GoRules visual editor, without a code deployment.
- GoRules is self-hosted and free to run. It is called from Spring Boot over a plain REST API — GoRules does not publish an official Java/JVM SDK (confirmed bindings are Node.js, Python, Rust), so the integration is a network call (`GoRulesClient`), not an embedded library. See `02-technical-design.md` §6 for the exact call contract and the note on verifying it against the installed GoRules server version.
- Decisions are deterministic and explainable: for any output, the exact rule/branch that fired can be inspected — an auditability property an LLM-based approach would not have.

## 11. Non-Functional Considerations

| Concern | Approach |
|---|---|
| Availability | Temporal Server + MongoDB + GoRules run as resilient self-hosted services (can be clustered later); no dependency on external AI vendor uptime. |
| Cost | Zero per-request AI cost — no LLM subscription. Infra cost only (compute for Temporal, MongoDB, GoRules — all self-hostable). |
| Explainability | Every agent decision traceable to a specific rule in a versioned JDM file. |
| Auditability | Claim read-model (answers, documents, decisions, scores) stored in MongoDB; full workflow event history retained in Temporal. |
| Extensibility | New claim types/documents/rules added via GoRules decision-model edits, not new code, in most cases. |
| Security | File upload validation (type/size) before storage; standard REST auth (JWT/OAuth2) between Angular and Spring Boot; MongoDB/Temporal/GoRules access restricted to the backend service network. |

## 12. Deployment View (Boxes)

```
┌───────────────────────────────────────────────────────────────────────┐
│  TARGET MACHINE / ENVIRONMENT                                          │
│                                                                          │
│   ┌────────────────┐        ┌───────────────────────────────────────┐  │
│   │ Angular Portal   │──────▶│  Spring Boot App (single JVM)          │  │
│   │ (Nginx / dev      │       │   - REST Controller                      │  │
│   │  server)          │       │   - Temporal Worker (bg thread pool)     │  │
│   └────────────────┘        └───────────┬───────────────────┬─────────┘  │
│                                          │                    │            │
│                                          ▼                    ▼            │
│                              ┌─────────────────────┐  ┌─────────────────┐ │
│                              │  Temporal Server      │  │  MongoDB          │ │
│                              │  (+ Web UI)             │  │  (read-model +    │ │
│                              │                          │  │   GridFS files)   │ │
│                              └─────────────────────┘  └─────────────────┘ │
│                                          │                                  │
│                                          ▼                                  │
│                              ┌─────────────────────┐                       │
│                              │  GoRules Server        │                       │
│                              │  (decision editor +     │                       │
│                              │   evaluation API)       │                       │
│                              └─────────────────────┘                       │
└───────────────────────────────────────────────────────────────────────┘
```

All components are self-hostable, with no mandatory external SaaS dependency — consistent with the constraint of no LLM subscription. The Spring Boot process is the only component doing two jobs at once (serving HTTP + running the Temporal Worker); the other three are independent processes it connects to over the network.

## 13. Assumptions & Constraints

- No LLM (cloud or local) is used; "AI" is rule-based decisioning via GoRules plus classical heuristics (keyword scoring, optional OCR).
- Angular, Spring Boot, and MongoDB are the mandated stack.
- Temporal Server and GoRules are self-hosted (open-source editions), not paid cloud offerings.
- GoRules is integrated via its REST API, not an embedded Java library — verify the exact evaluation endpoint contract against the installed GoRules server version before relying on it (see `02-technical-design.md`).
- Downstream system-of-record integration is out of scope for this version (noted as future scope).
