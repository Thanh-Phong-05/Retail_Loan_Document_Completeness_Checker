package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.services.EvidenceExportService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dossiers")
class EvidenceExportController {
    private static final MediaType ZIP = MediaType.parseMediaType("application/zip");
    private final EvidenceExportService exports;

    EvidenceExportController(EvidenceExportService exports) {
        this.exports = exports;
    }

    @GetMapping(value = "/{applicationId}/export.zip", produces = "application/zip")
    ResponseEntity<byte[]> download(@PathVariable String applicationId,
                                    @RequestParam(required = false) String dossierVersion,
                                    Authentication authentication) {
        var bundle = exports.generate(applicationId, dossierVersion, authentication);
        return ResponseEntity.ok()
                .contentType(ZIP)
                .contentLength(bundle.bytes().length)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(bundle.filename()).build().toString())
                .body(bundle.bytes());
    }
}
