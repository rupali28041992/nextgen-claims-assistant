package com.nextgen.claims.workflow;

import java.util.List;
import java.util.Map;

/**
 * Data types passed between the workflow and its activities. Kept as
 * records in one file for cohesion — all cross activity/workflow boundary,
 * so must stay serializable via Temporal's default Jackson data converter
 * (Jackson 2.15+, bundled by Spring Boot 3.3.x, supports records natively).
 */
public final class AgentTypes {

    private AgentTypes() {}

    public record IntentResult(String intentSummary, String urgency) {}

    public record ClassificationResult(String claimType, String claimReason, double confidence) {}

    public record QuestionField(String name, String label, String type, boolean required) {}

    /** Wrapper matching the GoRules question-decision output shape: { "fields": [...] }. */
    public record QuestionAgentOutput(List<QuestionField> fields) {}

    /** Wrapper matching the GoRules document-decision output shape: { "requiredDocuments": [...] }. */
    public record DocumentAgentOutput(List<String> requiredDocuments) {}

    public record ValidationOutcome(String status, List<String> issues) {}

    public record RecommendationOutcome(double readinessScore, List<String> missingItems, List<String> suggestions) {}

    /**
     * Metadata-only representation of an uploaded document. File bytes are
     * stored to GridFS by the REST layer BEFORE the workflow is called —
     * Temporal persists all workflow/activity inputs in its event history,
     * so raw file bytes must never be passed into a workflow or activity.
     * extractedText is populated by an OCR step in a later phase; null
     * until then, per the technical design doc §7 note on the Validation
     * Agent.
     */
    public record DocumentUploadInput(String docType, String fileRef, String fileName,
                                       String fileExtension, long fileSizeBytes, String extractedText) {}

    public record ClaimDocumentInfo(String docType, String fileRef, String status, List<String> issues) {}

    public record ClaimSnapshot(String claimId, String description, String intentSummary, String urgency,
                                 String claimType, String claimReason, double classificationConfidence,
                                 Map<String, Object> answers, List<ClaimDocumentInfo> documents,
                                 double readinessScore, List<String> missingItems, List<String> suggestions,
                                 String status) {}

    public record ClaimResult(String claimId, String status) {}
}
