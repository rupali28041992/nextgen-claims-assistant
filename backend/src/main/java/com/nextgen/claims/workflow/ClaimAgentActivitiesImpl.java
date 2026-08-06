package com.nextgen.claims.workflow;

import com.nextgen.claims.gorules.GoRulesClient;
import com.nextgen.claims.gorules.GoRulesProperties;
import com.nextgen.claims.model.Claim;
import com.nextgen.claims.model.ClaimDocument;
import com.nextgen.claims.repository.ClaimRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static com.nextgen.claims.workflow.AgentTypes.*;

/**
 * Implements the six agents by calling GoRules for the decision and then
 * writing the outcome onto the MongoDB read-model (the `claims` collection
 * is no longer the source of truth once Temporal owns orchestration state
 * — see README/HLD note on this shift — but is kept up to date after every
 * step for reporting/support tooling).
 */
@Component
public class ClaimAgentActivitiesImpl implements ClaimAgentActivities {

    private final GoRulesClient goRulesClient;
    private final GoRulesProperties goRulesProperties;
    private final ClaimRepository claimRepository;

    public ClaimAgentActivitiesImpl(GoRulesClient goRulesClient,
                                     GoRulesProperties goRulesProperties,
                                     ClaimRepository claimRepository) {
        this.goRulesClient = goRulesClient;
        this.goRulesProperties = goRulesProperties;
        this.claimRepository = claimRepository;
    }

    @Override
    public IntentResult runIntentAgent(String claimId, String description) {
        Map<String, Object> output = goRulesClient.evaluate(
                goRulesProperties.getDecisions().getIntent(),
                Map.of("description", description == null ? "" : description));

        String intentSummary = (String) output.getOrDefault("intentSummary", "");
        String urgency = (String) output.getOrDefault("urgency", "normal");

        updateClaim(claimId, claim -> {
            claim.setDescription(description);
            claim.setIntentSummary(intentSummary);
            claim.setUrgency(urgency);
            claim.setStatus("IN_PROGRESS");
        });

        return new IntentResult(intentSummary, urgency);
    }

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

    @Override
    @SuppressWarnings("unchecked")
    public QuestionAgentOutput runQuestionAgent(String claimId, String claimType) {
        Map<String, Object> output = goRulesClient.evaluate(
                goRulesProperties.getDecisions().getQuestion(),
                Map.of("claimType", claimType));

        List<Map<String, Object>> rawFields = (List<Map<String, Object>>) output.getOrDefault("fields", List.of());
        List<QuestionField> fields = rawFields.stream()
                .map(f -> new QuestionField(
                        (String) f.get("name"),
                        (String) f.get("label"),
                        (String) f.get("type"),
                        Boolean.TRUE.equals(f.get("required"))))
                .toList();

        return new QuestionAgentOutput(fields);
    }

    @Override
    @SuppressWarnings("unchecked")
    public DocumentAgentOutput runDocumentAgent(String claimId, String claimType, Map<String, Object> answers) {
        Map<String, Object> output = goRulesClient.evaluate(
                goRulesProperties.getDecisions().getDocument(),
                Map.of("claimType", claimType, "answers", answers == null ? Map.of() : answers));

        List<String> requiredDocuments = (List<String>) output.getOrDefault("requiredDocuments", List.of());
        return new DocumentAgentOutput(requiredDocuments);
    }

    @Override
    @SuppressWarnings("unchecked")
    public ValidationOutcome runValidationAgent(String claimId, DocumentUploadInput document, String claimType) {
        Map<String, Object> output = goRulesClient.evaluate(
                goRulesProperties.getDecisions().getValidation(),
                Map.of(
                        "docType", document.docType(),
                        "fileExtension", document.fileExtension() == null ? "" : document.fileExtension(),
                        "fileSizeBytes", document.fileSizeBytes(),
                        "extractedText", document.extractedText() == null ? "" : document.extractedText()
                ));

        String status = (String) output.getOrDefault("status", "unreadable");
        List<String> issues = (List<String>) output.getOrDefault("issues", List.of());

        updateClaim(claimId, claim -> {
            claim.getDocuments().removeIf(d -> d.getDocType().equals(document.docType()));
            ClaimDocument claimDocument = new ClaimDocument(document.docType(), document.fileRef());
            claimDocument.setStatus(status);
            claimDocument.setIssues(issues);
            claim.getDocuments().add(claimDocument);
        });

        return new ValidationOutcome(status, issues);
    }

    @Override
    @SuppressWarnings("unchecked")
    public RecommendationOutcome runRecommendationAgent(String claimId) {
        Claim claim = claimRepository.findById(claimId)
                .orElseThrow(() -> new IllegalArgumentException("Claim not found: " + claimId));

        Map<String, Object> input = Map.of(
                "claimType", claim.getClaimType() == null ? "" : claim.getClaimType(),
                "answers", claim.getAnswers() == null ? Map.of() : claim.getAnswers(),
                "documents", claim.getDocuments().stream()
                        .map(d -> Map.of("docType", d.getDocType(), "status", d.getStatus()))
                        .toList()
        );

        Map<String, Object> output = goRulesClient.evaluate(
                goRulesProperties.getDecisions().getRecommendation(), input);

        double readinessScore = output.get("readinessScore") == null ? 0.0 : ((Number) output.get("readinessScore")).doubleValue();
        List<String> missingItems = (List<String>) output.getOrDefault("missingItems", List.of());
        List<String> suggestions = (List<String>) output.getOrDefault("suggestions", List.of());

        updateClaim(claimId, c -> {
            c.setReadinessScore(readinessScore);
            c.setMissingItems(missingItems);
            c.setSuggestions(suggestions);
            if (missingItems.isEmpty()) {
                c.setStatus("READY");
            }
        });

        return new RecommendationOutcome(readinessScore, missingItems, suggestions);
    }

    private void updateClaim(String claimId, java.util.function.Consumer<Claim> mutator) {
        Claim claim = claimRepository.findById(claimId).orElseGet(() -> {
            Claim fresh = new Claim();
            fresh.setId(claimId);
            return fresh;
        });
        mutator.accept(claim);
        claim.setUpdatedAt(Instant.now());
        claimRepository.save(claim);
    }
}
