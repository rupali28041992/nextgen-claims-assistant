package com.nextgen.claims.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.nextgen.claims.workflow.AgentTypes.*;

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

    private String claimId;
    private String description;
    private String claimType;
    private String claimReason;
    private double classificationConfidence;
    private Map<String, Object> answers = new HashMap<>();
    private final List<ClaimDocumentInfo> documents = new ArrayList<>();
    private double readinessScore;
    private List<String> missingItems = new ArrayList<>();
    private List<String> suggestions = new ArrayList<>();
    private String status = "DRAFT";

    private boolean submitRequested = false;

    @Override
    public ClaimResult run() {
        this.claimId = Workflow.getInfo().getWorkflowId();
        Workflow.await(() -> submitRequested);
        return new ClaimResult(claimId, status);
    }

    @Override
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

    @Override
    public void confirmClaimType(String claimType) {
        this.claimType = claimType;
    }

    @Override
    public List<QuestionField> getQuestions() {
        return activities.runQuestionAgent(claimId, claimType).fields();
    }

    @Override
    public void submitAnswers(Map<String, Object> answers) {
        this.answers = answers;
    }

    @Override
    public List<String> getRequiredDocuments() {
        return activities.runDocumentAgent(claimId, claimType, answers).requiredDocuments();
    }

    @Override
    public ValidationOutcome uploadDocument(DocumentUploadInput document) {
        ValidationOutcome outcome = activities.runValidationAgent(claimId, document, claimType);

        documents.removeIf(d -> d.docType().equals(document.docType()));
        documents.add(new ClaimDocumentInfo(document.docType(), document.fileRef(), outcome.status(), outcome.issues()));

        return outcome;
    }

    @Override
    public RecommendationOutcome getReadiness() {
        RecommendationOutcome outcome = activities.runRecommendationAgent(claimId);
        this.readinessScore = outcome.readinessScore();
        this.missingItems = outcome.missingItems();
        this.suggestions = outcome.suggestions();
        if (missingItems.isEmpty()) {
            this.status = "READY";
        }
        return outcome;
    }

    @Override
    public ClaimResult submit() {
        this.status = "SUBMITTED";
        this.submitRequested = true;
        return new ClaimResult(claimId, status);
    }

    @Override
    public ClaimSnapshot getSnapshot() {
        return new ClaimSnapshot(claimId, description, null, null, claimType, claimReason,
                classificationConfidence, answers, documents, readinessScore, missingItems, suggestions, status);
    }
}
