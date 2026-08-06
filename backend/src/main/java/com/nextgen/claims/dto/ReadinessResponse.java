package com.nextgen.claims.dto;

import java.util.List;

public class ReadinessResponse {
    private double readinessScore;
    private List<String> missingItems;
    private List<String> suggestions;

    public ReadinessResponse() {}

    public ReadinessResponse(double readinessScore, List<String> missingItems, List<String> suggestions) {
        this.readinessScore = readinessScore;
        this.missingItems = missingItems;
        this.suggestions = suggestions;
    }

    public double getReadinessScore() { return readinessScore; }
    public void setReadinessScore(double readinessScore) { this.readinessScore = readinessScore; }

    public List<String> getMissingItems() { return missingItems; }
    public void setMissingItems(List<String> missingItems) { this.missingItems = missingItems; }

    public List<String> getSuggestions() { return suggestions; }
    public void setSuggestions(List<String> suggestions) { this.suggestions = suggestions; }
}
