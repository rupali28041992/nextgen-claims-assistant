package com.nextgen.claims.gorules;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Binds to the `gorules.*` properties in application.yml. The exact
 * evaluate-path-template MUST be confirmed against the GoRules server
 * documentation on the target machine — the value here is a placeholder
 * assumption, not a verified GoRules API contract. Decision keys map to
 * whatever ID/slug each decision graph is saved under in the GoRules
 * editor on the target machine (rename here to match, no code change
 * needed elsewhere).
 */
@Component
@ConfigurationProperties(prefix = "gorules")
public class GoRulesProperties {

    private String baseUrl;
    private String evaluatePathTemplate = "/api/decisions/{key}/evaluate";
    private Decisions decisions = new Decisions();

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }

    public String getEvaluatePathTemplate() { return evaluatePathTemplate; }
    public void setEvaluatePathTemplate(String evaluatePathTemplate) { this.evaluatePathTemplate = evaluatePathTemplate; }

    public Decisions getDecisions() { return decisions; }
    public void setDecisions(Decisions decisions) { this.decisions = decisions; }

    public static class Decisions {
        private String intent;
        private String classification;
        private String question;
        private String document;
        private String validation;
        private String recommendation;

        public String getIntent() { return intent; }
        public void setIntent(String intent) { this.intent = intent; }

        public String getClassification() { return classification; }
        public void setClassification(String classification) { this.classification = classification; }

        public String getQuestion() { return question; }
        public void setQuestion(String question) { this.question = question; }

        public String getDocument() { return document; }
        public void setDocument(String document) { this.document = document; }

        public String getValidation() { return validation; }
        public void setValidation(String validation) { this.validation = validation; }

        public String getRecommendation() { return recommendation; }
        public void setRecommendation(String recommendation) { this.recommendation = recommendation; }
    }
}
