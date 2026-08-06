package com.nextgen.claims.workflow;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

import java.util.List;
import java.util.Map;

import static com.nextgen.claims.workflow.AgentTypes.*;

/**
 * One workflow execution per claim session (workflowId == claimId). Each
 * portal step is a Temporal Update — synchronous request/response from the
 * caller's point of view, but (unlike a Query) able to invoke activities.
 * The workflow itself just waits between updates in a fixed order; there
 * is no autonomous branching or agent-to-agent negotiation.
 *
 * Maps 1:1 onto the REST endpoints in ClaimController.
 */
@WorkflowInterface
public interface ClaimSubmissionWorkflow {

    @WorkflowMethod
    ClaimResult run();

    /** POST /api/claims/{id}/describe */
    @UpdateMethod
    DescribeUpdateResult describe(String description);

    /** POST /api/claims/{id}/confirm-type */
    @UpdateMethod
    void confirmClaimType(String claimType);

    /** GET /api/claims/{id}/questions */
    @UpdateMethod
    List<QuestionField> getQuestions();

    /** PUT /api/claims/{id}/answers */
    @UpdateMethod
    void submitAnswers(Map<String, Object> answers);

    /** GET /api/claims/{id}/required-documents */
    @UpdateMethod
    List<String> getRequiredDocuments();

    /** POST /api/claims/{id}/documents */
    @UpdateMethod
    ValidationOutcome uploadDocument(DocumentUploadInput document);

    /** GET /api/claims/{id}/readiness */
    @UpdateMethod
    RecommendationOutcome getReadiness();

    /** POST /api/claims/{id}/submit */
    @UpdateMethod
    ClaimResult submit();

    @QueryMethod
    ClaimSnapshot getSnapshot();

    record DescribeUpdateResult(IntentResult intent, ClassificationResult classification) {}
}
