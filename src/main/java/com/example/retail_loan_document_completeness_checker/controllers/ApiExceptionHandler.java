package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.EvidenceExportException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileStorageException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileValidationException;
import com.example.retail_loan_document_completeness_checker.exceptions.ProcessStartException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestControllerAdvice
public class ApiExceptionHandler {
    @Value("${spring.servlet.multipart.max-file-size:20MB}")
    private DataSize maxFileSize;

    @Value("${spring.servlet.multipart.max-request-size:100MB}")
    private DataSize maxRequestSize;

    @ExceptionHandler(ConfirmException.class)
    ProblemDetail confirmFailure(ConfirmException exception) {
        return problem(exception.status(), exception.title(), exception.getMessage(), exception.code());
    }

    @ExceptionHandler(DossierFileAccessException.class)
    ProblemDetail fileAccessFailure(DossierFileAccessException exception) {
        return problem(exception.status(), "File access denied", exception.getMessage(), exception.code());
    }

    @ExceptionHandler(DossierNotFoundException.class)
    ProblemDetail dossierNotFound(DossierNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "Dossier not found", exception.getMessage(), "DOSSIER_NOT_FOUND");
    }

    @ExceptionHandler(EvidenceExportException.class)
    ProblemDetail exportFailure(EvidenceExportException exception) {
        return problem(exception.status(), "Evidence export failed", exception.getMessage(), exception.code());
    }

    @ExceptionHandler({FileValidationException.class, MethodArgumentNotValidException.class})
    ProblemDetail invalidRequest(Exception exception) {
        String detail = exception instanceof FileValidationException
                ? exception.getMessage()
                : "The request metadata is invalid";
        return problem(HttpStatus.BAD_REQUEST, "Invalid dossier upload", detail, "INVALID_DOSSIER_UPLOAD");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ProblemDetail uploadTooLarge(MaxUploadSizeExceededException exception) {
        long limit = exception.getMaxUploadSize();
        String detail = limit >= 0 && limit == maxFileSize.toBytes() && !maxFileSize.equals(maxRequestSize)
                ? "A document exceeds the configured per-file size limit"
                : "The upload exceeds the configured per-file or total request size limit";
        ProblemDetail problem = problem(HttpStatus.CONTENT_TOO_LARGE, "Upload too large", detail, "UPLOAD_TOO_LARGE");
        problem.setProperty("maxFileSizeBytes", maxFileSize.toBytes());
        problem.setProperty("maxRequestSizeBytes", maxRequestSize.toBytes());
        return problem;
    }

    @ExceptionHandler(FileStorageException.class)
    ProblemDetail storageFailure() {
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Document storage failed",
                "The uploaded documents could not be stored", "DOCUMENT_STORAGE_FAILED");
    }

    @ExceptionHandler(ProcessStartException.class)
    ProblemDetail processFailure(ProcessStartException exception) {
        return problem(HttpStatus.BAD_GATEWAY, "Camunda process start failed",
                exception.getMessage(), "CAMUNDA_PROCESS_START_FAILED");
    }

    private ProblemDetail problem(HttpStatus status, String title, String detail, String code) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return problem;
    }
}
