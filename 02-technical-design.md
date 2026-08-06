# NextGen Claims Assistant — Technical Design Document (TDD)

## 1. Scope

Implementation-level design matching the actual code under
`nextgen-claims-assistant/backend` and `nextgen-claims-assistant/frontend`.
This document walks through every package, class, and file in the codebase,
in the order a request actually flows through them, plus the exact
Maven/config values used. See `01-high-level-design.md` for the
architecture rationale (why Temporal, why GoRules).

## 2. Technology Stack (as built)

| Layer | Technology | Confirmed in code |
|---|---|---|
| Frontend | Angular, standalone components, reactive forms | `frontend/src/app/*` |
| Backend API | Spring Boot 3.3.2, Java 17 | `backend/pom.xml` |
| Orchestration | Temporal Java SDK `1.25.1` (self-hosted Temporal Server) | `backend/pom.xml`, `config/TemporalConfig.java` |
| Decisioning | GoRules server, called over plain REST (no Java SDK exists) | `gorules/GoRulesClient.java` |
| Persistence | MongoDB via Spring Data MongoDB — **read-model only**, not orchestration state | `repository/ClaimRepository.java` |
| Document storage | MongoDB GridFS | `service/DocumentStorageService.java` |
| Not yet wired in | Tesseract OCR for document content checks | `extractedText` is always `null` today — see §8 |

No LLM component, no paid AI API, anywhere in this stack.

## 3. Backend Package Layout (what's actually in the repo)

```
backend/src/main/java/com/nextgen/claims/
├── ClaimsAssistantApplication.java     Spring Boot entry point
├── controller/
│   └── ClaimController.java           REST layer — talks ONLY to the Temporal WorkflowClient
├── workflow/
│   ├── AgentTypes.java                 All cross-boundary data types (records)
│   ├── ClaimSubmissionWorkflow.java     Workflow interface (1 per claim session)
│   ├── ClaimSubmissionWorkflowImpl.java Workflow implementation
│   ├── ClaimAgentActivities.java        Activity interface — the 6 agents
│   └── ClaimAgentActivitiesImpl.java    Activity implementation — calls GoRules + writes read-model
├── gorules/
│   ├── GoRulesClient.java              REST caller to the GoRules server
│   └── GoRulesProperties.java          Binds `gorules.*` config
├── config/
│   ├── TemporalConfig.java             Wires WorkflowServiceStubs, WorkflowClient, Worker
│   └── MongoStorageConfig.java         Wires GridFsTemplate
├── service/
│   └── DocumentStorageService.java     Uploads file bytes to GridFS before the workflow is called
├── model/
│   ├── Claim.java                       MongoDB read-model document
│   └── ClaimDocument.java               Embedded sub-document (one per uploaded file)
├── repository/
│   └── ClaimRepository.java            Spring Data MongoDB repository for Claim
└── dto/
    ├── DescribeRequest.java / DescribeResponse.java
    ├── ConfirmTypeRequest.java
    ├── AnswersRequest.java
    └── ReadinessResponse.java
```

Note what's **not** in this list versus the earlier Phase 1 build: there is no `ClaimOrchestratorService` and no per-agent `@Service` classes (`IntentAgentService`, `ClassificationAgentService`, etc.) — that logic has moved into `ClaimAgentActivitiesImpl`, which delegates the actual decision to GoRules. There are also no `ClaimTypeRule`, `QuestionTemplate`, `DocumentRequirement`, or `ValidationRule` model/repository classes — those lookup tables have moved into GoRules decision models (see `mongo/gorules-decision-specs.md`).

## 4. `AgentTypes.java` — the shared data contract

Every type that crosses a workflow/activity boundary is a Java `record`, all defined in one file for cohesion. This matters because **Temporal serializes every argument and return value of every Activity/Update call** via its default Jackson data converter — these records must stay plain data (no behavior, nothing non-serializable):

| Record | Shape | Used by |
|---|---|---|
| `IntentResult` | `(intentSummary, urgency)` | Intent Agent output |
| `ClassificationResult` | `(claimType, claimReason, confidence)` | Classification Agent output |
| `QuestionField` | `(name, label, type, required)` | One form field |
| `QuestionAgentOutput` | `(fields: List<QuestionField>)` | Question Agent output |
| `DocumentAgentOutput` | `(requiredDocuments: List<String>)` | Document Agent output |
| `ValidationOutcome` | `(status, issues: List<String>)` | Validation Agent output |
| `RecommendationOutcome` | `(readinessScore, missingItems, suggestions)` | Recommendation Agent output |
| `DocumentUploadInput` | `(docType, fileRef, fileName, fileExtension, fileSizeBytes, extractedText)` | Passed into the workflow — **metadata only, never raw file bytes** |
| `ClaimDocumentInfo` | `(docType, fileRef, status, issues)` | In-workflow record of one uploaded document |
| `ClaimSnapshot` | full claim state | Returned by the workflow's Query method |
| `ClaimResult` | `(claimId, status)` | Returned by `run()` and `submit()` |

The `DocumentUploadInput` design point is important: Temporal persists every Update's input in its **event history** permanently, so passing raw file bytes through it would bloat that history indefinitely. `ClaimController.uploadDocument` stores the file to GridFS *first*, then only passes the resulting `fileRef` (a GridFS ObjectId string) plus small metadata into the workflow.

## 5. The Workflow — `ClaimSubmissionWorkflow` / `Impl`

**One workflow execution per claim.** `workflowId` = `claimId` (a UUID generated by the controller, not a Mongo `_id`).

```java
@WorkflowInterface
public interface ClaimSubmissionWorkflow {
    @WorkflowMethod ClaimResult run();
    @UpdateMethod DescribeUpdateResult describe(String description);
    @UpdateMethod void confirmClaimType(String claimType);
    @UpdateMethod List<QuestionField> getQuestions();
    @UpdateMethod void submitAnswers(Map<String, Object> answers);
    @UpdateMethod List<String> getRequiredDocuments();
    @UpdateMethod ValidationOutcome uploadDocument(DocumentUploadInput document);
    @UpdateMethod RecommendationOutcome getReadiness();
    @UpdateMethod ClaimResult submit();
    @QueryMethod ClaimSnapshot getSnapshot();
}
```

**Why every step is `@UpdateMethod`, not `@SignalMethod` or `@QueryMethod`** — this is a correction from an earlier draft of this design, which assumed Signals (fire-and-forget) plus separate Queries. In the actual implementation:
- A **Signal** has no return value the caller can wait on — wrong fit, since Angular needs an immediate response (e.g., the suggested claim type) after every step.
- A **Query** must be side-effect-free and **cannot call an Activity** — wrong fit, since every one of the six agents needs to call GoRules, which is only possible from an Update or the main workflow method.
- An **Update** supports exactly what's needed: synchronous request/response, and permission to call Activities.

`ClaimSubmissionWorkflowImpl` holds the claim's live state as plain instance fields (`claimType`, `answers`, `documents`, `readinessScore`, etc.) — Temporal's replay mechanism is what makes these durable across backend restarts, not any explicit persistence call in this class:

```java
public class ClaimSubmissionWorkflowImpl implements ClaimSubmissionWorkflow {

    private final ClaimAgentActivities activities = Workflow.newActivityStub(
            ClaimAgentActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofSeconds(30))
                    .setRetryOptions(RetryOptions.newBuilder()
                            .setMaximumAttempts(3)
                            .setInitialInterval(Duration.ofSeconds(1))
                            .setBackoffCoefficient(2.0)
                            .build())
                    .build());

    private String claimId, description, claimType, claimReason, status = "DRAFT";
    private double classificationConfidence, readinessScore;
    private Map<String, Object> answers = new HashMap<>();
    private final List<ClaimDocumentInfo> documents = new ArrayList<>();
    private List<String> missingItems = new ArrayList<>(), suggestions = new ArrayList<>();
    private boolean submitRequested = false;

    public ClaimResult run() {
        this.claimId = Workflow.getInfo().getWorkflowId();
        Workflow.await(() -> submitRequested);   // the ONLY blocking wait in the main method —
        return new ClaimResult(claimId, status); // every step is driven by an inbound Update, not a loop
    }

    public DescribeUpdateResult describe(String description) {
        this.description = description;
        this.status = "IN_PROGRESS";
        IntentResult intent = activities.runIntentAgent(claimId, description);
        ClassificationResult classification = activities.runClassificationAgent(claimId, description);
        this.claimType = classification.claimType();
        this.claimReason = classification.claimReason();
        this.classificationConfidence = classification.confidence();
        return new DescribeUpdateResult(intent, classification);
    }
    // confirmClaimType, getQuestions, submitAnswers, getRequiredDocuments,
    // uploadDocument, getReadiness each follow the same shape: mutate a field
    // and/or call one activity, return the result.

    public ClaimResult submit() {
        this.status = "SUBMITTED";
        this.submitRequested = true;   // unblocks run()'s Workflow.await — workflow execution ends here
        return new ClaimResult(claimId, status);
    }
}
```

**Retry policy** (set once, applies to every activity call from this workflow): 3 attempts max, 1s initial backoff, 2.0x multiplier — covers transient GoRules HTTP failures and MongoDB write hiccups without any per-agent custom logic.

## 6. The Activities — `ClaimAgentActivities` / `Impl` (the six agents)

```java
@ActivityInterface
public interface ClaimAgentActivities {
    IntentResult runIntentAgent(String claimId, String description);
    ClassificationResult runClassificationAgent(String claimId, String description);
    QuestionAgentOutput runQuestionAgent(String claimId, String claimType);
    DocumentAgentOutput runDocumentAgent(String claimId, String claimType, Map<String, Object> answers);
    ValidationOutcome runValidationAgent(String claimId, DocumentUploadInput document, String claimType);
    RecommendationOutcome runRecommendationAgent(String claimId);
}
```

Every implementation in `ClaimAgentActivitiesImpl` follows the same three-step shape:

1. **Call GoRules** — `goRulesClient.evaluate(decisionKey, inputMap)`, where `decisionKey` comes from `GoRulesProperties.getDecisions().getX()` (configured in `application.yml`, see §9).
2. **Map the raw `Map<String, Object>` JSON response** back into the typed record (`IntentResult`, `ClassificationResult`, etc.).
3. **Write the relevant fields onto the MongoDB read-model** via `updateClaim(claimId, mutator)` — a private helper that loads-or-creates the `Claim` document, applies a `Consumer<Claim>` mutation, stamps `updatedAt`, and saves.

Concretely, for the Classification Agent:

```java
@Override
public ClassificationResult runClassificationAgent(String claimId, String description) {
    Map<String, Object> output = goRulesClient.evaluate(
            goRulesProperties.getDecisions().getClassification(),
            Map.of("description", description == null ? "" : description));

    String claimType = (String) output.get("claimType");
    String claimReason = (String) output.get("claimReason");
    double confidence = output.get("confidence") == null ? 0.0 : ((Number) output.get("confidence")).doubleValue();

    updateClaim(claimId, claim -> {
        claim.setClaimType(claimType);
        claim.setClaimReason(claimReason);
        claim.setClassificationConfidence(confidence);
    });

    return new ClassificationResult(claimType, claimReason, confidence);
}
```

`runRecommendationAgent` is the one exception that reads from MongoDB *before* calling GoRules — it needs the claim's current answers/documents (already written there by earlier activities) to build the GoRules input, since the workflow doesn't pass its entire in-memory state into every activity call.

**Business rule kept in Java, not in GoRules**: the confidence threshold for falling back to manual claim-type selection (< 0.6 → treat as unclassified) is enforced by GoRules itself in the `classification-decision` table (returns `claimType: null` below threshold — see `gorules-decision-specs.md`), and the Angular side (`ClaimDescribeComponent`) simply renders the manual dropdown whenever `suggestedClaimType` is null. No threshold logic duplicated in Java.

## 7. GoRules Integration — `GoRulesClient` / `GoRulesProperties`

```java
@Component
public class GoRulesClient {
    private final RestClient restClient;   // Spring's synchronous HTTP client, baseUrl = gorules.base-url
    private final GoRulesProperties properties;

    public Map<String, Object> evaluate(String decisionKey, Map<String, Object> input) {
        String path = properties.getEvaluatePathTemplate().replace("{key}", decisionKey);
        return restClient.post().uri(path).body(input).retrieve().body(Map.class);
    }
}
```

**This is the one integration point that is an assumption, not a verified contract.** GoRules does not publish an official Java/JVM SDK (confirmed SDKs: Node.js, Python, Rust) — so `GoRulesClient` calls a REST endpoint shaped as `POST {baseUrl}/api/decisions/{key}/evaluate`. Before relying on this in a real environment:
1. Install the actual GoRules server.
2. Check its documentation/OpenAPI spec for the real decision-evaluation endpoint path and payload shape.
3. Update `gorules.evaluate-path-template` in `application.yml` if it differs — no code change needed, since the path is templated via config.

`GoRulesProperties` binds the `gorules.*` config block, including a `decisions` sub-object mapping each agent to its GoRules decision key/ID:

```java
@ConfigurationProperties(prefix = "gorules")
public class GoRulesProperties {
    private String baseUrl;
    private String evaluatePathTemplate = "/api/decisions/{key}/evaluate";
    private Decisions decisions; // .intent, .classification, .question, .document, .validation, .recommendation
}
```

## 8. Validation Agent — Document Checks (No LLM, No OCR Yet)

The `validation-decision` GoRules model (see `gorules-decision-specs.md` §5) receives:
```
{ docType, fileExtension, fileSizeBytes, extractedText }
```
and checks: file extension against an allow-list, file size against a max, and (if configured for that `docType`) a substring match against `extractedText`.

**Current gap, explicitly**: `ClaimController.uploadDocument` always passes `extractedText = null` — there is no OCR step wired in yet. This means any document type whose GoRules rule requires a text-pattern match can never pass validation today. This is flagged in both `gorules-decision-specs.md` §5 and the project README as a Phase 4 item (Tesseract OCR), not a silent bug.

## 9. REST API — `ClaimController` (Angular ↔ Spring Boot ↔ Temporal)

| Endpoint | Method | Controller action | Workflow call |
|---|---|---|---|
| `/api/claims` | POST | Generates a UUID claimId, starts a new workflow execution (`WorkflowClient.start(workflow::run)`) | `run()` (async start) |
| `/api/claims/{id}/describe` | POST | `workflowStub(id).describe(text)` | Update `describe` |
| `/api/claims/{id}/confirm-type` | POST | `workflowStub(id).confirmClaimType(type)` | Update `confirmClaimType` |
| `/api/claims/{id}/questions` | GET | `workflowStub(id).getQuestions()` | Update `getQuestions` |
| `/api/claims/{id}/answers` | PUT | `workflowStub(id).submitAnswers(map)` | Update `submitAnswers` |
| `/api/claims/{id}/required-documents` | GET | `workflowStub(id).getRequiredDocuments()` | Update `getRequiredDocuments` |
| `/api/claims/{id}/documents` | POST (multipart) | `DocumentStorageService.store(...)` → GridFS, then `workflowStub(id).uploadDocument(input)` | Update `uploadDocument` |
| `/api/claims/{id}/readiness` | GET | `workflowStub(id).getReadiness()` | Update `getReadiness` |
| `/api/claims/{id}/submit` | POST | `workflowStub(id).submit()` | Update `submit` |

`workflowStub(claimId)` is a one-liner: `workflowClient.newWorkflowStub(ClaimSubmissionWorkflow.class, claimId)` — Temporal routes the call to whichever Worker currently owns that workflow execution; the controller code does not need to know which JVM/process is actually running it (relevant once you scale to multiple backend instances behind the same Temporal Server).

Every response is plain structured JSON — Angular never receives free text generated by an LLM.

## 10. Temporal Wiring — `TemporalConfig`

```java
@Configuration
public class TemporalConfig {
    @Bean WorkflowServiceStubs workflowServiceStubs() { ... }   // gRPC connection to temporal.target
    @Bean WorkflowClient workflowClient(...) { ... }             // used by ClaimController to start/call workflows
    @Bean WorkerFactory workerFactory(WorkflowClient client, ClaimAgentActivitiesImpl activities) {
        WorkerFactory factory = WorkerFactory.newInstance(client);
        Worker worker = factory.newWorker(taskQueue);
        worker.registerWorkflowImplementationTypes(ClaimSubmissionWorkflowImpl.class);
        worker.registerActivitiesImplementations(activities);
        return factory;
    }
    @Bean ApplicationRunner startTemporalWorkers(WorkerFactory workerFactory) {
        return args -> workerFactory.start();   // begins long-polling Temporal Server for work
    }
}
```

This single configuration class is what makes the Spring Boot process run as **both** a REST server and a Temporal Worker in the same JVM — `WorkerFactory.start()` runs as a background thread pool alongside the embedded Tomcat handling HTTP requests.

## 11. Document Storage — `DocumentStorageService` + `MongoStorageConfig`

```java
@Configuration
public class MongoStorageConfig {
    @Bean GridFsTemplate gridFsTemplate(MongoDatabaseFactory dbFactory, MongoTemplate mongoTemplate) {
        return new GridFsTemplate(dbFactory, mongoTemplate.getConverter());
    }
}
```

```java
@Service
public class DocumentStorageService {
    public String store(String claimId, String docType, MultipartFile file) {
        // stores file.getInputStream() to GridFS with metadata {claimId, docType}
        // returns the GridFS ObjectId as a hex string — this becomes fileRef
    }
}
```

Called from `ClaimController.uploadDocument` **before** the workflow is touched — this ordering is deliberate (see §4/§6's note on Temporal event history size limits).

## 12. `application.yml` (actual values in the repo)

```yaml
server:
  port: 8081

spring:
  data:
    mongodb:
      uri: mongodb://localhost:27017/nextgen_claims

temporal:
  target: 127.0.0.1:7233
  namespace: default
  task-queue: claims-task-queue

gorules:
  base-url: http://localhost:3000
  evaluate-path-template: /api/decisions/{key}/evaluate
  decisions:
    intent: intent-decision
    classification: classification-decision
    question: question-decision
    document: document-decision
    validation: validation-decision
    recommendation: recommendation-decision
```

Every value under `temporal.*` and `gorules.*` should be verified against the real installed servers on the target machine — see the project README's setup section.

## 13. MongoDB — Read-Model Only

`Claim` (in `model/Claim.java`) is the only persisted domain model; there are no `ClaimTypeRule`, `QuestionTemplate`, `DocumentRequirement`, or `ValidationRule` collections in this build — that logic lives in GoRules now. The `claims` collection schema, seeded via `mongo/init-mongo.js`, exists purely as a projection for reporting/support tooling — **Temporal's own event history is the actual source of truth** for an in-flight claim; nothing reads live orchestration state from MongoDB.

```javascript
db.createCollection("claims", {
  validator: { $jsonSchema: { /* see mongo/init-mongo.js for the full schema */ } }
});
db.claims.createIndex({ status: 1 });
```

`_id` is a `String` set explicitly to the `claimId` (the UUID Temporal uses as `workflowId`), not the default MongoDB `ObjectId` — set the first time `ClaimAgentActivitiesImpl.updateClaim` writes a given claim.

## 14. Angular Structure (unchanged from Phase 1)

```
frontend/src/app/
├── claim-describe/     free text + claim type confirm dropdown
├── claim-questions/    dynamic FormGroup built from field metadata returned by the backend
├── claim-documents/    upload widgets + inline validation status
├── claim-review/       readiness score + checklist + submit button
├── services/claim.service.ts    wraps every REST call in §9
└── models/claim-session.model.ts
```

The Angular layer required **no changes** between Phase 1 and Phase 2/3 — the REST contract (§9) is identical; only what happens behind `ClaimController` changed. This is the main practical benefit of keeping the workflow/activity method signatures aligned with the original REST endpoints.

## 15. Phased Delivery Plan (status)

| Phase | Scope | Status |
|---|---|---|
| 1 | Plain Spring `@Service` agents + MongoDB lookup collections, no Temporal/GoRules | Superseded — code removed |
| 2 | GoRules: classification/question/document/validation/recommendation logic moved into JDM decision models, called via `GoRulesClient` | **Built** (§6, §7) — decision tables must be created in the GoRules editor per `gorules-decision-specs.md` |
| 3 | Temporal: `ClaimSubmissionWorkflow` + Activities, durable/resumable claim sessions | **Built** (§5, §6, §10) |
| 4 | OCR (Tesseract) wired into the Validation Agent; Temporal timers for stalled-claim reminders | Not started — `extractedText` always `null` today (§8) |
| 5 (future) | Downstream system-of-record integration on submit | Out of scope |

## 16. Open Items / Assumptions to Confirm on the Target Machine

- **GoRules REST contract** (§7) — the evaluation endpoint path/payload shape is an assumption; verify against the real installed GoRules server.
- **Temporal SDK/Server version compatibility** — `temporal-sdk:1.25.1` requires Temporal Server support for Update handlers (`@UpdateMethod`); confirm the installed server version supports this (Temporal Server ≥ 1.21 generally does, but verify).
- Authentication/authorization between Angular and Spring Boot — not implemented in this codebase.
- OCR extraction (§8) — not implemented; any `validationRules`-equivalent GoRules rule requiring `requiredTextPatterns` will always fail until this lands.
