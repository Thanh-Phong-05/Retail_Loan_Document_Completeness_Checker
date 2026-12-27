package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.exceptions.EvidenceExportException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileStorageException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileValidationException;
import com.example.retail_loan_document_completeness_checker.exceptions.ProcessStartException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final int AUDIT_DETAILS_MAX_LENGTH = 1000;
    private static final Pattern DOSSIER_PATH_APP_ID =
            Pattern.compile("^/api/v1/dossiers/([A-Za-z0-9_-]{1,50})(?:/.*)?$");

    private final ObjectProvider<ApplicationRepository> applicationRepositories;
    private final ObjectProvider<AuditLogRepository> auditLogRepositories;

    @Value("${spring.servlet.multipart.max-file-size:20MB}")
    private DataSize maxFileSize;

    @Value("${spring.servlet.multipart.max-request-size:100MB}")
    private DataSize maxRequestSize;

    @Autowired
    public ApiExceptionHandler(
            ObjectProvider<ApplicationRepository> applicationRepositories,
            ObjectProvider<AuditLogRepository> auditLogRepositories
    ) {
        this.applicationRepositories = applicationRepositories;
        this.auditLogRepositories = auditLogRepositories;
    }

    public ApiExceptionHandler() {
        this(null, null);
    }

    @ExceptionHandler(ConfirmException.class)
    ProblemDetail confirmFailure(ConfirmException exception, HttpServletRequest request) {
        if (exception.status() == HttpStatus.CONFLICT) {
            log.warn("CONFIRM_CONFLICT path={} code={} detail={}",
                    relativePath(request),
                    PiiMaskingUtil.maskText(exception.code()),
                    PiiMaskingUtil.maskText(exception.getMessage()));
        }
        return problem(exception.status(), exception.title(), exception.getMessage(), exception.code());
    }

    @ExceptionHandler(DossierFileAccessException.class)
    ProblemDetail fileAccessFailure(
            DossierFileAccessException exception,
            HttpServletRequest request,
            Authentication authentication
    ) {
        if (exception.status() == HttpStatus.FORBIDDEN) {
            recordForbiddenAudit(exception.code(), exception.getMessage(), request, authentication);
        }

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
    ProblemDetail accessDenied(HttpServletRequest request, Authentication authentication) {
        recordForbiddenAudit("ACCESS_DENIED", "You do not have permission to perform this action",
                request, authentication);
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

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail databaseFailure(DataAccessException exception) {
        log.error("Database access error occurred", exception);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Database error",
                "A database error occurred; please contact support", "DATABASE_ERROR");
    }

    @ExceptionHandler(FileValidationException.class)
    ProblemDetail invalidUpload(FileValidationException exception) {
        boolean unavailable = "SCAN_UNAVAILABLE".equals(exception.reasonCode());
        boolean timedOut = "BATCH_TIMEOUT".equals(exception.reasonCode());
        boolean rejected = "SCAN_REJECTED".equals(exception.reasonCode());
        var result = problem(unavailable || timedOut ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_REQUEST,
                "Invalid dossier upload", exception.getMessage(),
                unavailable || rejected || timedOut ? exception.reasonCode() : "INVALID_DOSSIER_UPLOAD");
        result.setProperty("reasonCode", exception.reasonCode());
        if (!exception.items().isEmpty()) result.setProperty("items", exception.items());
        return result;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidRequestBody(MethodArgumentNotValidException exception) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        exception.getBindingResult().getFieldErrors().forEach(error -> {
            String rawMessage = error.getDefaultMessage() != null ? error.getDefaultMessage() : "Invalid value";
            fieldErrors.putIfAbsent(error.getField(), PiiMaskingUtil.maskText(rawMessage));
        });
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

    private void recordForbiddenAudit(
            String code,
            String message,
            HttpServletRequest request,
            Authentication authentication
    ) {
        String path = relativePath(request);
        String safeActor = authentication != null ? PiiMaskingUtil.maskIdentifier(authentication.getName()) : "anonymous";
        String safePath = PiiMaskingUtil.maskText(path);
        String safeCode = PiiMaskingUtil.maskText(code);
        String safeMessage = PiiMaskingUtil.maskText(message);
        String details = "reason=" + safeCode
                + ";actor=" + safeActor
                + ";path=" + safePath
                + ";detail=" + safeMessage;
        log.warn("SECURITY_AUDIT HTTP_FORBIDDEN {}", details);

        if (!isFallbackAuditPath(path) || applicationRepositories == null || auditLogRepositories == null) {
            return;
        }
        Matcher matcher = DOSSIER_PATH_APP_ID.matcher(path);
        if (!matcher.matches()) {
            return;
        }
        String applicationId = matcher.group(1);
        ApplicationRepository appRepo = applicationRepositories.getIfAvailable();
        AuditLogRepository auditRepo = auditLogRepositories.getIfAvailable();
        if (appRepo == null || auditRepo == null) {
            return;
        }
        try {
            Application app = appRepo.findById(applicationId).orElse(null);
            if (app == null) {
                return;
            }
            String action = isCrossLenderCode(code) ? "CROSS_LENDER_ACCESS_DENIED" : "ACCESS_DENIED";
            String persistedDetails = "reason=" + safeCode
                    + ";actor=" + safeActor
                    + ";targetLender=" + PiiMaskingUtil.maskText(LenderContextResolver.normalizeLenderId(app.getLenderId()))
                    + ";path=" + safePath;
            AuditLog audit = new AuditLog();
            audit.setAuditLogId(UUID.randomUUID().toString());
            audit.setAction(action);
            audit.setDetails(truncate(PiiMaskingUtil.maskText(persistedDetails), AUDIT_DETAILS_MAX_LENGTH));
            audit.setCreatedAt(Instant.now());
            audit.setApplication(app);
            auditRepo.save(audit);
        } catch (RuntimeException ex) {
            log.warn("Could not persist forbidden audit log for {}", PiiMaskingUtil.maskText(applicationId));
        }
    }

    private static String relativePath(HttpServletRequest request) {
        if (request == null || request.getRequestURI() == null) {
            return "";
        }
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }

    private static boolean isFallbackAuditPath(String path) {
        return path.contains("/request-supplement")
                || path.contains("/supplement-requests")
                || path.contains("/invalidate")
                || path.contains("/reopen-review")
                || path.contains("/stale/")
                || path.contains("/decision-history");
    }

    private static boolean isCrossLenderCode(String code) {
        return "CROSS_LENDER_ACCESS_DENIED".equals(code)
                || "CROSS_LENDER_HEADER_MISMATCH".equals(code)
                || "AMBIGUOUS_LENDER_CLAIM".equals(code);
    }

    private boolean isGovernanceOrRoleCode(String code) {
        if (code == null) {
            return false;
        }
        return code.equals("MAKER_CHECKER_SAME_USER_FORBIDDEN")
                || code.equals("SELF_APPROVAL_DENIED")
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
                || code.equals("UPLOAD_ROLE_DENIED")
                || code.equals("DOSSIER_ACCESS_DENIED")
                || code.equals("CONFIRM_ACCESS_DENIED")
                || code.equals("CONFIRM_AUTHENTICATION_REQUIRED")
                || code.equals("AUTHENTICATION_REQUIRED");
    }

    private ProblemDetail problem(HttpStatus status, String title, String detail, String code) {
        String safeDetail = PiiMaskingUtil.maskText(detail);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, safeDetail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return problem;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}