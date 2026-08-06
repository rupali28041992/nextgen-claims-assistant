# NextGen Claims Assistant — Implementation (Phase 2/3: Temporal + GoRules)

Multi-agent claims portal. No LLM anywhere. Orchestration runs as a
**Temporal workflow** (one execution per claim session); each of the six
agents is a Temporal **Activity** that delegates its decision to a
**GoRules** decision model instead of hardcoded Java rules. This supersedes
the earlier Phase 1 build (plain Spring services + MongoDB lookup
collections) — see `../nextgen-claims-assistant-docs/02-technical-design.md`
section 10 for the full phased plan.

## Structure

```
nextgen-claims-assistant/
├── backend/     Spring Boot app (Java 17, Maven)
│   ├── controller/   REST layer — talks to the Temporal workflow, not agent services directly
│   ├── workflow/      ClaimSubmissionWorkflow + ClaimAgentActivities (the 6 agents)
│   ├── gorules/       GoRulesClient — REST calls to the self-hosted GoRules server
│   ├── config/        TemporalConfig (worker/client wiring), MongoStorageConfig (GridFS)
│   ├── service/       DocumentStorageService (GridFS upload)
│   └── model/         Claim, ClaimDocument — MongoDB READ-MODEL only (see note below)
└── frontend/    Angular app — 4-screen claim journey (unchanged from Phase 1)
```

## Two assumptions to verify on the target machine before relying on this

1. **GoRules has no confirmed official Java/JVM SDK** (confirmed bindings:
   Node.js, Python, Rust). `GoRulesClient` therefore calls GoRules as a
   **self-hosted REST service** — `POST {baseUrl}/api/decisions/{key}/evaluate`.
   Verify this path against whatever GoRules server version you install, and
   adjust `gorules.evaluate-path-template` in `application.yml` if it differs.
   If a JVM binding does exist for your installed version, swapping it in
   removes a network hop but doesn't change any calling code's shape.
2. **GoRules decision graphs (`.jdm` files) are normally authored visually**
   in the GoRules editor — they are not hand-written here. See
   `../nextgen-claims-assistant-docs/mongo/gorules-decision-specs.md` for the
   exact input/output schema and rule rows to recreate, per agent, in the
   GoRules editor on the target machine.

## Architectural shift from Phase 1

- **Temporal is now the source of truth** for an in-flight claim (durable,
  replayable workflow state) — not MongoDB. Each portal step is a Temporal
  **Update** (not a Query — Queries must be side-effect-free and cannot call
  activities, but every step here needs to call GoRules).
- **MongoDB's `claims` collection is now a read-model projection only** —
  the workflow/activities write to it after each step for
  reporting/support-tooling purposes, but the portal never reads
  in-progress state from Mongo directly; it always talks to the workflow.
- The Phase 1 rule-lookup collections (`claimTypeRules`, `questionTemplates`,
  `documentRequirements`, `validationRules`) are **removed** — that logic
  now lives in GoRules decision models. See
  `../nextgen-claims-assistant-docs/mongo/init-mongo.js` (updated) and
  `gorules-decision-specs.md`.
- Uploaded file bytes go straight to **MongoDB GridFS** via
  `DocumentStorageService`, before the workflow is called — Temporal
  persists all activity/workflow inputs in its event history, so raw file
  bytes must never cross that boundary. Only the GridFS file reference
  (`fileRef`) is passed to the workflow.

## Prerequisites (target machine)

- Java 17+, Maven
- Node.js + Angular CLI
- **MongoDB** (read-model + GridFS storage)
- **Temporal Server** (self-hosted, e.g. via `temporalio/auto-setup` Docker
  image) — confirm the SDK version in `backend/pom.xml`
  (`io.temporal:temporal-sdk:1.25.1`) is compatible with the installed
  server version; bump if not.
- **GoRules server** (self-hosted) with the six decision graphs from
  `gorules-decision-specs.md` created in its editor.

## Setup

1. **Start MongoDB**, then run the (now much smaller) init script:
   ```bash
   mongosh mongodb://localhost:27017 ../nextgen-claims-assistant-docs/mongo/init-mongo.js
   ```
   This only creates the `claims` read-model collection now.

2. **Start Temporal Server** and confirm it's reachable at the address in
   `temporal.target` (`application.yml`, default `127.0.0.1:7233`).

3. **Start the GoRules server**, and in its editor, create the six decision
   graphs described in `gorules-decision-specs.md`, named to match
   `gorules.decisions.*` in `application.yml`. Confirm `gorules.base-url`
   and `gorules.evaluate-path-template` match the actual server.

4. **Run the backend**:
   ```bash
   cd backend
   mvn spring-boot:run
   ```
   This single process is both the REST API and the Temporal Worker (they
   share the JVM — see `TemporalConfig`).

5. **Run the frontend**:
   ```bash
   cd frontend
   npm install
   npm start
   ```

## End-to-end flow

1. Angular loads → `POST /api/claims` starts a new `ClaimSubmissionWorkflow`
   execution (workflow ID = claim ID), status `DRAFT`.
2. User types a free-text description → `POST /api/claims/{id}/describe`
   sends a Temporal Update to the workflow, which runs the Intent Agent and
   Classification Agent activities (each calling GoRules). If confidence <
   0.6, no claim type is pre-selected — same manual-fallback UX as Phase 1.
3. User confirms/picks claim type → `POST /api/claims/{id}/confirm-type`.
4. Question screen loads → `GET /api/claims/{id}/questions` → Update →
   Question Agent activity → GoRules `question-decision`.
5. User submits answers → `PUT /api/claims/{id}/answers`.
6. Document screen loads → `GET /api/claims/{id}/required-documents` →
   Document Agent activity → GoRules `document-decision` (claim type +
   conditional rules against submitted answers).
7. User uploads each file → file bytes go to GridFS first
   (`DocumentStorageService`), then `POST /api/claims/{id}/documents` sends
   only the file reference/metadata into the workflow → Validation Agent
   activity → GoRules `validation-decision`.
8. Review screen loads → `GET /api/claims/{id}/readiness` → Recommendation
   Agent activity → GoRules `recommendation-decision` (weighted score).
9. If score ≥ 0.7, submit is enabled → `POST /api/claims/{id}/submit` sends
   an Update that ends the workflow with status `SUBMITTED`.

## What's still not included

- **OCR** (Tesseract) — `extractedText` is always passed as empty to the
  Validation Agent; content-pattern checks in `validation-decision` won't
  pass for document types that require them until this is wired in
  (flagged explicitly in `gorules-decision-specs.md` §5).
- **Downstream system-of-record integration** (e.g. a claims core system)
  on final submit — out of scope per the HLD non-goals.
- Authentication/authorization between Angular and Spring Boot.
