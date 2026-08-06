package com.nextgen.claims.service;

import com.mongodb.client.gridfs.model.GridFSUploadOptions;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.gridfs.GridFsTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * Stores uploaded document bytes in MongoDB GridFS. File bytes never enter
 * the Temporal workflow/activity boundary — only the returned fileRef
 * (GridFS ObjectId) is passed to the workflow, since Temporal persists all
 * activity/workflow inputs in its event history and is not designed to
 * carry large binary payloads.
 */
@Service
public class DocumentStorageService {

    private final GridFsTemplate gridFsTemplate;

    public DocumentStorageService(GridFsTemplate gridFsTemplate) {
        this.gridFsTemplate = gridFsTemplate;
    }

    public String store(String claimId, String docType, MultipartFile file) {
        try {
            GridFSUploadOptions options = new GridFSUploadOptions()
                    .metadata(new Document("claimId", claimId).append("docType", docType));
            ObjectId id = gridFsTemplate.store(file.getInputStream(), file.getOriginalFilename(),
                    file.getContentType(), options);
            return id.toHexString();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to store document for claim " + claimId, e);
        }
    }
}
