package com.nextgen.claims.workflow;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

import java.util.Map;

import static com.nextgen.claims.workflow.AgentTypes.*;

/**
 * The six agents, each as one Temporal Activity. Every method calls out to
 * GoRules for the actual decision and (except read-only lookups) persists
 * the resulting field(s) onto the MongoDB read-model — see
 * ClaimAgentActivitiesImpl for the implementation.
 */
@ActivityInterface
public interface ClaimAgentActivities {

    @ActivityMethod
    IntentResult runIntentAgent(String claimId, String description);

    @ActivityMethod
    ClassificationResult runClassificationAgent(String claimId, String description);

    @ActivityMethod
    QuestionAgentOutput runQuestionAgent(String claimId, String claimType);

    @ActivityMethod
    DocumentAgentOutput runDocumentAgent(String claimId, String claimType, Map<String, Object> answers);

    @ActivityMethod
    ValidationOutcome runValidationAgent(String claimId, DocumentUploadInput document, String claimType);

    @ActivityMethod
    RecommendationOutcome runRecommendationAgent(String claimId);
}
