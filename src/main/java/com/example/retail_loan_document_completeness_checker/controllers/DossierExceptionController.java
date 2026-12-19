package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DossierException;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Validated
@RestController
@RequestMapping("/api/v1/dossiers/{applicationId}/exceptions")
public class DossierExceptionController {

    private static final int AUDIT_DETAILS_MAX_LENGTH = 1000;

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final DossierExceptionRepository exceptionRepository;
    private final AuditLogRepository auditLogRepository;
    private final LenderContextResolver lenderContextResolver;

    @Autowired
    public DossierExceptionController(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            DossierExceptionRepository exceptionRepository,
            AuditLogRepository auditLogRepository,
            LenderContextResolver lenderContextResolver
    ) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.exceptionRepository = exceptionRepository;
        this.auditLogRepository = auditLogRepository;
        this.lenderContextResolver = lenderContextResolver != null ? lenderContextResolver : new LenderContextResolver();
    }

    public DossierExceptionController(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            DossierExceptionRepository exceptionRepository,
            AuditLogRepository auditLogRepository
    ) {
        this(applicationRepository, dossierVersionRepository, exceptionRepository, auditLogRepository, new LenderContextResolver());
    }

    public record CreateExceptionRequest(
            @NotNull DocType docType,
            @NotBlank @Size(max = 500) String basis,
            @Size(max = 300) String scope,
            @Min(1) @Max(90) Integer expiryDays
    ) {}

    public record DecideExceptionRequest(
            @NotBlank String decision,
            @Size(max = 500) String note
    ) {}

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<List<DossierException>> list(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication
    ) {
        requireReadStaff(authentication);
        Application app = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(authentication, app.getLenderId());

        Instant now = Instant.now();
        List<DossierException> list = exceptionRepository.findByApplicationIdOrderByCreatedAtDesc(applicationId)
                .stream()
                .map(ex -> {
                    boolean active = ex.getStatus() == DossierException.Status.PENDING
                            || ex.getStatus() == DossierException.Status.APPROVED;
                    if (active && ex.getExpiresAt() != null && ex.getExpiresAt().isBefore(now)) {
                        return copyWithStatus(ex, DossierException.Status.EXPIRED);
                    }
                    return ex;
                })
                .toList();
        return ResponseEntity.ok(list);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Transactional
    public ResponseEntity<?> create(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody CreateExceptionRequest request,
            Authentication authentication
    ) {
        requireStaff(authentication);

        if (request.docType() == DocType.NATIONAL_ID) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.BAD_REQUEST,
                    "Không thể miễn giảm nghĩa vụ định danh pháp lý bắt buộc (CCCD/CMND) theo quy định RFP REV 05."
            );
            problem.setTitle("Statutory obligation cannot be waived");
            problem.setProperty("code", "STATUTORY_OBLIGATION_NON_WAIVABLE");
            return ResponseEntity.badRequest().body(problem);
        }

        Application app = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(authentication, app.getLenderId());

        DossierVersion latest = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        Instant now = Instant.now();
        int days = request.expiryDays() != null ? request.expiryDays() : 14;

        DossierException ex = new DossierException();
        ex.setExceptionId(UUID.randomUUID().toString());
        ex.setApplicationId(applicationId);
        ex.setDossierVersion(latest.getVersionNumber());
        ex.setDocType(request.docType());
        ex.setBasis(request.basis().trim());
        ex.setScope(request.scope() != null && !request.scope().isBlank()
                ? request.scope().trim()
                : "Phiên bản v" + latest.getVersionNumber() + " · " + request.docType().name());
        ex.setRequestedBy(authentication.getName());
        ex.setStatus(DossierException.Status.PENDING);
        ex.setCreatedAt(now);
        ex.setExpiresAt(now.plus(Duration.ofDays(days)));
        exceptionRepository.save(ex);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction("EXCEPTION_REQUESTED");
        audit.setDetails(truncate("Đề xuất ngoại lệ cho " + request.docType() + " bởi " + authentication.getName()
                + " (hạn " + days + " ngày): " + ex.getBasis(), AUDIT_DETAILS_MAX_LENGTH));
        audit.setCreatedAt(now);
        audit.setApplication(app);
        auditLogRepository.save(audit);

        return ResponseEntity.status(HttpStatus.CREATED).body(ex);
    }

    @PostMapping(value = "/{exceptionId}/decide", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Transactional
    public ResponseEntity<?> decide(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String exceptionId,
            @Valid @RequestBody DecideExceptionRequest request,
            Authentication authentication
    ) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to decide an exception request"
            );
        }
        if (!PersistedDossierFileScope.hasRole(authentication, "CHECKER")) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.FORBIDDEN,
                    "Chỉ tài khoản CHECKER được ủy quyền mới có quyền phê duyệt/từ chối ngoại lệ."
            );
            problem.setTitle("Access denied");
            problem.setProperty("code", "CHECKER_ROLE_REQUIRED");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem);
        }

        Application app = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(authentication, app.getLenderId());

        DossierException ex = exceptionRepository.findById(exceptionId)
                .filter(candidate -> applicationId.equals(candidate.getApplicationId()))
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        Instant now = Instant.now();
        if (ex.getStatus() != DossierException.Status.PENDING) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.CONFLICT,
                    "Yêu cầu ngoại lệ đã được xử lý hoặc đã hết hạn (" + ex.getStatus() + ")."
            );
            problem.setTitle("Exception already resolved");
            problem.setProperty("code", "EXCEPTION_ALREADY_DECIDED");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
        }

        if (ex.getExpiresAt() != null && ex.getExpiresAt().isBefore(now)) {
            ex.setStatus(DossierException.Status.EXPIRED);
            exceptionRepository.save(ex);
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.CONFLICT,
                    "Yêu cầu ngoại lệ đã quá hạn phê duyệt."
            );
            problem.setTitle("Exception expired");
            problem.setProperty("code", "EXCEPTION_EXPIRED");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
        }

        if (ex.getRequestedBy() == null || ex.getRequestedBy().isBlank()
                || authentication.getName().equalsIgnoreCase(ex.getRequestedBy())) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.FORBIDDEN,
                    "Vi phạm nguyên tắc Maker-Checker (RFP REV 02): Người đề xuất ngoại lệ không được tự phê duyệt yêu cầu của chính mình."
            );
            problem.setTitle("Self-approval denied");
            problem.setProperty("code", "SELF_APPROVAL_DENIED");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem);
        }

        String upper = request.decision().trim().toUpperCase(Locale.ROOT);
        DossierException.Status nextStatus;
        if ("APPROVED".equals(upper)) {
            nextStatus = DossierException.Status.APPROVED;
        } else if ("REJECTED".equals(upper)) {
            nextStatus = DossierException.Status.REJECTED;
        } else {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.BAD_REQUEST, "Quyết định phải là APPROVED hoặc REJECTED.");
            problem.setTitle("Invalid exception decision");
            problem.setProperty("code", "INVALID_EXCEPTION_DECISION");
            return ResponseEntity.badRequest().body(problem);
        }

        ex.setStatus(nextStatus);
        ex.setApprovedBy(authentication.getName());
        ex.setDecisionNote(request.note() != null ? request.note().trim() : null);
        ex.setDecidedAt(now);
        exceptionRepository.save(ex);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction("EXCEPTION_" + nextStatus.name());
        audit.setDetails(truncate("Ngoại lệ " + ex.getDocType() + " được " + authentication.getName()
                + " chuyển sang " + nextStatus.name()
                + (ex.getDecisionNote() != null ? " — " + ex.getDecisionNote() : ""), AUDIT_DETAILS_MAX_LENGTH));
        audit.setCreatedAt(now);
        audit.setApplication(app);
        auditLogRepository.save(audit);

        return ResponseEntity.ok(ex);
    }

    private static DossierException copyWithStatus(DossierException src, DossierException.Status status) {
        DossierException copy = new DossierException();
        copy.setExceptionId(src.getExceptionId());
        copy.setApplicationId(src.getApplicationId());
        copy.setDossierVersion(src.getDossierVersion());
        copy.setDocType(src.getDocType());
        copy.setBasis(src.getBasis());
        copy.setScope(src.getScope());
        copy.setRequestedBy(src.getRequestedBy());
        copy.setApprovedBy(src.getApprovedBy());
        copy.setDecisionNote(src.getDecisionNote());
        copy.setStatus(status);
        copy.setExpiresAt(src.getExpiresAt());
        copy.setCreatedAt(src.getCreatedAt());
        copy.setDecidedAt(src.getDecidedAt());
        return copy;
    }

    private void requireReadStaff(Authentication authentication) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to access exceptions"
            );
        }
        boolean staff = PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER")
                || PersistedDossierFileScope.hasRole(authentication, "CHECKER");
        if (!staff) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "EXCEPTION_ACCESS_DENIED",
                    "Only OFFICER, REVIEWER, or CHECKER can access exceptions"
            );
        }
    }

    private void requireStaff(Authentication authentication) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to create an exception request"
            );
        }
        boolean staff = PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER");
        if (!staff) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "EXCEPTION_ACCESS_DENIED",
                    "Only OFFICER or REVIEWER can create an exception request"
            );
        }
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}