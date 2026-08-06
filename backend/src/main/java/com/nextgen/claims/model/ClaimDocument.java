package com.nextgen.claims.model;

import java.util.ArrayList;
import java.util.List;

public class ClaimDocument {

    private String docType;
    private String fileRef;
    private String status = "pending"; // pending | valid | unreadable | wrong-type
    private List<String> issues = new ArrayList<>();

    public ClaimDocument() {}

    public ClaimDocument(String docType, String fileRef) {
        this.docType = docType;
        this.fileRef = fileRef;
    }

    public String getDocType() { return docType; }
    public void setDocType(String docType) { this.docType = docType; }

    public String getFileRef() { return fileRef; }
    public void setFileRef(String fileRef) { this.fileRef = fileRef; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public List<String> getIssues() { return issues; }
    public void setIssues(List<String> issues) { this.issues = issues; }
}
