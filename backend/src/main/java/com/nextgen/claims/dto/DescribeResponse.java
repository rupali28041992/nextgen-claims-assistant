package com.nextgen.claims.dto;

public class DescribeResponse {
    private String intentSummary;
    private String urgency;
    private String suggestedClaimType;
    private String claimReason;
    private double confidence;

    public DescribeResponse() {}

    public DescribeResponse(String intentSummary, String urgency, String suggestedClaimType, String claimReason, double confidence) {
        this.intentSummary = intentSummary;
        this.urgency = urgency;
        this.suggestedClaimType = suggestedClaimType;
        this.claimReason = claimReason;
        this.confidence = confidence;
    }

    public String getIntentSummary() { return intentSummary; }
    public void setIntentSummary(String intentSummary) { this.intentSummary = intentSummary; }

    public String getUrgency() { return urgency; }
    public void setUrgency(String urgency) { this.urgency = urgency; }

    public String getSuggestedClaimType() { return suggestedClaimType; }
    public void setSuggestedClaimType(String suggestedClaimType) { this.suggestedClaimType = suggestedClaimType; }

    public String getClaimReason() { return claimReason; }
    public void setClaimReason(String claimReason) { this.claimReason = claimReason; }

    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }
}
