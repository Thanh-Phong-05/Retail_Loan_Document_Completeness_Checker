package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.DocumentContent;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.ReviewDocumentRequest;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@Service
public class DossierService {

    private final FileStorageService fileStorageService;
    private final DossierPersistenceService persistenceService;
    private final DossierProcessStarter processStarter;

    public DossierService(
            FileStorageService fileStorageService,
            DossierPersistenceService persistenceService,
            DossierProcessStarter processStarter
    ) {
        this.fileStorageService = fileStorageService;
        this.persistenceService = persistenceService;
        this.processStarter = processStarter;
    }

    public DossierResponse upload(UploadDossierRequest request, List<MultipartFile> files) {
        return upload(request, files, null);
    }

    public DossierResponse upload(UploadDossierRequest request, List<MultipartFile> files, String manifestPolicyVersion) {
        var batch = fileStorageService.receive(files, request.inventory());
        List<StoredFile> storedFiles = batch.files();
        DossierResponse response;
        try {
            response = persistenceService.saveUpload(request, storedFiles, batch.inventory(), manifestPolicyVersion);
        } catch (RuntimeException exception) {
            fileStorageService.deleteAll(storedFiles);
            throw exception;
        }

        if (batch.inventory() == null || !batch.inventory().incomplete()) {
            processStarter.start(response.applicationId(), response.version());
        }
        return response;
    }

    public DossierResponse getLatest(String applicationId) {
        return persistenceService.getLatest(applicationId);
    }

    public List<DossierResponse> getAllDossiers() {
        return persistenceService.getAllLatest();
    }

    public List<DossierResponse> getAllDossiers(String applicantName) {
        return persistenceService.getAllLatest(applicantName);
    }

    public List<DossierResponse> getAllDossiers(String name, Authentication actor,
                                                 Pageable pageable) {
        return persistenceService.getAllLatest(name, actor, pageable);
    }

    public DocumentContent getFileContent(String applicationId, String fileId) {
        DocumentFile documentFile = persistenceService.getDocumentFile(applicationId, fileId);
        Resource resource = fileStorageService.loadAsResource(documentFile.getStoredFileName(), documentFile.getFileHashSha256());
        return new DocumentContent(
                resource,
                documentFile.getFileName(),
                documentFile.getContentType()
        );
    }

    public DossierResponse reviewDocument(
            String applicationId,
            String fileId,
            ReviewDocumentRequest request,
            String actorId
    ) {
        return persistenceService.reviewDocument(applicationId, fileId, request, actorId);
    }

    public Map<String, Object> exportEvidencePackage(String applicationId, String exportedBy) {
        return persistenceService.exportEvidencePackage(applicationId, exportedBy);
    }
}
