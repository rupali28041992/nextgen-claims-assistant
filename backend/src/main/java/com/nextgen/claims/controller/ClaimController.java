package com.nextgen.claims.controller;

import com.nextgen.claims.dto.AnswersRequest;
import com.nextgen.claims.dto.ConfirmTypeRequest;
import com.nextgen.claims.dto.DescribeRequest;
import com.nextgen.claims.dto.DescribeResponse;
import com.nextgen.claims.dto.ReadinessResponse;
import com.nextgen.claims.service.DocumentStorageService;
import com.nextgen.claims.workflow.AgentTypes.ClaimDocumentInfo;
import com.nextgen.claims.workflow.AgentTypes.DocumentUploadInput;
import com.nextgen.claims.workflow.AgentTypes.ValidationOutcome;
import com.nextgen.claims.workflow.ClaimSubmissionWorkflow;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/claims")
@CrossOrigin(origins = "http://localhost:4200")
public class ClaimController {

    private final WorkflowClient workflowClient;
    private final DocumentStorageService documentStorageService;
    private final String taskQueue;

    public ClaimController(WorkflowClient workflowClient,
                            DocumentStorageService documentStorageService,
                            @Value("${temporal.task-queue}") String taskQueue) {
        this.workflowClient = workflowClient;
        this.documentStorageService = documentStorageService;
        this.taskQueue = taskQueue;
    }

    @PostMapping
    public ResponseEntity<Map<String, String>> createClaim() {
        String claimId = UUID.randomUUID().toString();
        ClaimSubmissionWorkflow workflow = workflowClient.newWorkflowStub(
                ClaimSubmissionWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(claimId)
                        .setTaskQueue(taskQueue)
                        .build());
        WorkflowClient.start(workflow::run);
        return ResponseEntity.ok(Map.of("claimId", claimId));
    }

    @PostMapping("/{id}/describe")
    public ResponseEntity<DescribeResponse> describe(@PathVariable String id, @RequestBody DescribeRequest request) {
        var result = workflowStub(id).describe(request.getText());
        return ResponseEntity.ok(new DescribeResponse(
                result.intent().intentSummary(),
                result.intent().urgency(),
                result.classification().claimType(),
                result.classification().claimReason(),
                result.classification().confidence()));
    }

    @PostMapping("/{id}/confirm-type")
    public ResponseEntity<Map<String, Boolean>> confirmType(@PathVariable String id, @RequestBody ConfirmTypeRequest request) {
        workflowStub(id).confirmClaimType(request.getClaimType());
        return ResponseEntity.ok(Map.of("ack", true));
    }

    @GetMapping("/{id}/questions")
    public ResponseEntity<?> getQuestions(@PathVariable String id) {
        return ResponseEntity.ok(workflowStub(id).getQuestions());
    }

    @PutMapping("/{id}/answers")
    public ResponseEntity<Map<String, Boolean>> submitAnswers(@PathVariable String id, @RequestBody AnswersRequest request) {
        workflowStub(id).submitAnswers(request.getAnswers());
        return ResponseEntity.ok(Map.of("ack", true));
    }

    @GetMapping("/{id}/required-documents")
    public ResponseEntity<List<String>> getRequiredDocuments(@PathVariable String id) {
        return ResponseEntity.ok(workflowStub(id).getRequiredDocuments());
    }

    @PostMapping("/{id}/documents")
    public ResponseEntity<ClaimDocumentInfo> uploadDocument(@PathVariable String id,
                                                             @RequestParam String docType,
                                                             @RequestParam MultipartFile file) {
        String fileRef = documentStorageService.store(id, docType, file);
        String extension = extractExtension(file.getOriginalFilename());

        DocumentUploadInput input = new DocumentUploadInput(
                docType, fileRef, file.getOriginalFilename(), extension, file.getSize(), null);

        ValidationOutcome outcome = workflowStub(id).uploadDocument(input);
        return ResponseEntity.ok(new ClaimDocumentInfo(docType, fileRef, outcome.status(), outcome.issues()));
    }

    @GetMapping("/{id}/readiness")
    public ResponseEntity<ReadinessResponse> getReadiness(@PathVariable String id) {
        var outcome = workflowStub(id).getReadiness();
        return ResponseEntity.ok(new ReadinessResponse(outcome.readinessScore(), outcome.missingItems(), outcome.suggestions()));
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<Map<String, String>> submit(@PathVariable String id) {
        var result = workflowStub(id).submit();
        return ResponseEntity.ok(Map.of("status", result.status()));
    }

    private ClaimSubmissionWorkflow workflowStub(String claimId) {
        return workflowClient.newWorkflowStub(ClaimSubmissionWorkflow.class, claimId);
    }

    private String extractExtension(String filename) {
        if (filename == null || !filename.contains(".")) {
            return null;
        }
        return filename.substring(filename.lastIndexOf('.') + 1);
    }
}
