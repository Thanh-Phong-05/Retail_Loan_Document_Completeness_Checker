package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.exceptions.EvidenceExportException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileStorageException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileValidationException;
import com.example.retail_loan_document_completeness_checker.exceptions.ProcessStartException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.LinkedHashMap;
import java.util.Map;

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
        String title;
        if (exception.status() == HttpStatus.UNAUTHORIZED) {
            title = "Authentication required";
        } else if ("INVALID_LENDER_ID".equals(exception.code())) {
            title = "Invalid lender header";
        } else if (isGovernanceOrRoleCode(exception.code())) {
            title = "Access denied";
        } else {
            title = "File access denied";
        }
        return problem(exception.status(), title, exception.getMessage(), exception.code());
    }

    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail accessDenied() {
        return problem(HttpStatus.FORBIDDEN, "Access denied",
                "You do not have permission to perform this action", "ACCESS_DENIED");
    }

    @ExceptionHandler(DossierNotFoundException.class)
    ProblemDetail dossierNotFound(DossierNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "Dossier not found", exception.getMessage(), "DOSSIER_NOT_FOUND");
    }

    @ExceptionHandler(EvidenceExportException.class)
    ProblemDetail exportFailure(EvidenceExportException exception) {
        return problem(exception.status(), "Evidence export failed", exception.getMessage(), exception.code());
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail optimisticLockFailure() {
        return problem(HttpStatus.CONFLICT, "Version conflict",
                "The resource was updated by another request; reload and retry", "VERSION_CONFLICT");
    }

    @ExceptionHandler(FileValidationException.class)
    ProblemDetail invalidUpload(FileValidationException exception) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid dossier upload", exception.getMessage(), "INVALID_DOSSIER_UPLOAD");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidRequestBody(MethodArgumentNotValidException exception) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        exception.getBindingResult().getFieldErrors().forEach(error ->
                fieldErrors.putIfAbsent(
                        error.getField(),
                        error.getDefaultMessage() != null ? error.getDefaultMessage() : "Invalid value"
                )
        );
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Invalid dossier upload",
                "The request metadata is invalid", "INVALID_DOSSIER_UPLOAD");
        problem.setProperty("errors", fieldErrors);
        return problem;
    }

    @ExceptionHandler({ConstraintViolationException.class, HandlerMethodValidationException.class})
    ProblemDetail invalidParameters() {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request parameter",
                "One or more request parameters failed validation", "INVALID_REQUEST_PARAMETER");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail illegalArgument(IllegalArgumentException exception) {
        String detail = exception.getMessage() != null && !exception.getMessage().isBlank()
                ? exception.getMessage()
                : "The request argument is invalid";
        return problem(HttpStatus.BAD_REQUEST, "Invalid argument", detail, "INVALID_ARGUMENT");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadableBody() {
        return problem(HttpStatus.BAD_REQUEST, "Malformed request body",
                "The request JSON body could not be parsed", "MALFORMED_JSON");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ProblemDetail missingParameter(MissingServletRequestParameterException exception) {
        return problem(HttpStatus.BAD_REQUEST, "Missing request parameter",
                "Required parameter '" + exception.getParameterName() + "' is missing", "MISSING_PARAMETER");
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

    private boolean isGovernanceOrRoleCode(String code) {
        if (code == null) {
            return false;
        }
        return code.equals("MAKER_CHECKER_SAME_USER_FORBIDDEN")
                || code.equals("CROSS_LENDER_ACCESS_DENIED")
                || code.equals("CROSS_LENDER_HEADER_MISMATCH")
                || code.equals("AMBIGUOUS_LENDER_CLAIM")
                || code.equals("MAKER_ROLE_REQUIRED")
                || code.equals("CHECKER_ROLE_REQUIRED")
                || code.equals("REVIEWER_ROLE_REQUIRED")
                || code.equals("STAFF_ROLE_REQUIRED")
                || code.equals("DOCUMENT_REVIEW_DENIED")
                || code.equals("EXCEPTION_ACCESS_DENIED")
                || code.equals("STALE_ACCESS_DENIED")
                || code.equals("AUTHENTICATION_REQUIRED");
    }

    private ProblemDetail problem(HttpStatus status, String title, String detail, String code) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return problem;
    }
}