package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DossierException;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(DossierExceptionController.class);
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
    public ResponseEntity<List<DossierException>> list(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication
    ) {
        requireReadStaff(authentication);
        Application app = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        try {
            lenderContextResolver.requireSameLender(authentication, app.getLenderId());
        } catch (DossierFileAccessException ex) {
            // Không bọc @Transactional ở list() để bản ghi AuditLog commit bền vững trước khi trả 403.
            recordSecurityAudit(app, "CROSS_LENDER_ACCESS_DENIED", authentication, ex.code(),
                    "List exceptions blocked for applicationId=" + applicationId);
            throw ex;
        }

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
            return problemResponse(
                    HttpStatus.BAD_REQUEST,
                    "Statutory obligation cannot be waived",
                    "STATUTORY_OBLIGATION_NON_WAIVABLE",
                    "Không thể miễn giảm nghĩa vụ định danh pháp lý bắt buộc (CCCD/CMND) theo quy định RFP REV 05."
            );
        }

        Application app = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        try {
            lenderContextResolver.requireSameLender(authentication, app.getLenderId());
        } catch (DossierFileAccessException ex) {
            recordSecurityAudit(app, "CROSS_LENDER_ACCESS_DENIED", authentication, ex.code(),
                    "Create exception blocked for applicationId=" + applicationId);
            return problemResponse(ex.status(), "Access denied", ex.code(), ex.getMessage());
        }

        if (app.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            return problemResponse(
                    HttpStatus.CONFLICT,
                    "Dossier already confirmed",
                    "DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED",
                    "Không thể tạo ngoại lệ trên hồ sơ đã xác nhận READY_FOR_CREDIT_REVIEW khi chưa mở lại thẩm định."
            );
        }
        if (app.getCompletenessStatus() == CompletenessStatus.STALE) {
            return problemResponse(
                    HttpStatus.CONFLICT,
                    "Dossier is STALE",
                    "DOSSIER_STALE_RECONFIRM_REQUIRED",
                    "Không thể tạo ngoại lệ trên hồ sơ đang ở trạng thái STALE; vui lòng mở lại thẩm định trước."
            );
        }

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

        String safeActor = PiiMaskingUtil.maskIdentifier(authentication.getName());
        String safeBasis = PiiMaskingUtil.maskText(ex.getBasis());
        saveAudit(app, "EXCEPTION_REQUESTED",
                "Đề xuất ngoại lệ cho " + request.docType() + " bởi " + safeActor
                        + " (hạn " + days + " ngày): " + safeBasis,
                now);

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
            Application existing = applicationRepository.findById(applicationId).orElse(null);
            recordSecurityAudit(existing, "EXCEPTION_DECISION_DENIED", authentication, "CHECKER_ROLE_REQUIRED",
                    "Non-CHECKER attempted to decide exceptionId=" + exceptionId);
            return problemResponse(
                    HttpStatus.FORBIDDEN,
                    "Access denied",
                    "CHECKER_ROLE_REQUIRED",
                    "Chỉ tài khoản CHECKER được ủy quyền mới có quyền phê duyệt/từ chối ngoại lệ."
            );
        }

        Application app = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        try {
            lenderContextResolver.requireSameLender(authentication, app.getLenderId());
        } catch (DossierFileAccessException ex) {
            recordSecurityAudit(app, "CROSS_LENDER_ACCESS_DENIED", authentication, ex.code(),
                    "Decide exception blocked for applicationId=" + applicationId + ";exceptionId=" + exceptionId);
            return problemResponse(ex.status(), "Access denied", ex.code(), ex.getMessage());
        }

        if (app.getCompletenessStatus() == CompletenessStatus.STALE) {
            recordSecurityAudit(app, "EXCEPTION_DECISION_BLOCKED_STALE", authentication, "DOSSIER_STALE_RECONFIRM_REQUIRED",
                    "Decide exception blocked on STALE dossier;exceptionId=" + exceptionId);
            return problemResponse(
                    HttpStatus.CONFLICT,
                    "Dossier is STALE",
                    "DOSSIER_STALE_RECONFIRM_REQUIRED",
                    "Không thể phê duyệt/từ chối ngoại lệ trên hồ sơ đang ở trạng thái STALE; vui lòng mở lại thẩm định trước."
            );
        }

        DossierException ex = exceptionRepository.findById(exceptionId)
                .filter(candidate -> applicationId.equals(candidate.getApplicationId()))
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        Instant now = Instant.now();
        if (ex.getStatus() != DossierException.Status.PENDING) {
            return problemResponse(
                    HttpStatus.CONFLICT,
                    "Exception already resolved",
                    "EXCEPTION_ALREADY_DECIDED",
                    "Yêu cầu ngoại lệ đã được xử lý hoặc đã hết hạn (" + ex.getStatus() + ")."
            );
        }

        if (ex.getExpiresAt() != null && ex.getExpiresAt().isBefore(now)) {
            ex.setStatus(DossierException.Status.EXPIRED);
            exceptionRepository.save(ex);
            return problemResponse(
                    HttpStatus.CONFLICT,
                    "Exception expired",
                    "EXCEPTION_EXPIRED",
                    "Yêu cầu ngoại lệ đã quá hạn phê duyệt."
            );
        }

        if (ex.getRequestedBy() == null || ex.getRequestedBy().isBlank()
                || authentication.getName().equalsIgnoreCase(ex.getRequestedBy())) {
            recordSecurityAudit(app, "SELF_APPROVAL_DENIED", authentication, "SELF_APPROVAL_DENIED",
                    "Maker attempted to self-decide exceptionId=" + exceptionId);
            return problemResponse(
                    HttpStatus.FORBIDDEN,
                    "Self-approval denied",
                    "SELF_APPROVAL_DENIED",
                    "Vi phạm nguyên tắc Maker-Checker (RFP REV 02): Người đề xuất ngoại lệ không được tự phê duyệt yêu cầu của chính mình."
            );
        }

        String upper = request.decision().trim().toUpperCase(Locale.ROOT);
        DossierException.Status nextStatus;
        if ("APPROVED".equals(upper)) {
            nextStatus = DossierException.Status.APPROVED;
        } else if ("REJECTED".equals(upper)) {
            nextStatus = DossierException.Status.REJECTED;
        } else {
            return problemResponse(
                    HttpStatus.BAD_REQUEST,
                    "Invalid exception decision",
                    "INVALID_EXCEPTION_DECISION",
                    "Quyết định phải là APPROVED hoặc REJECTED."
            );
        }

        ex.setStatus(nextStatus);
        ex.setApprovedBy(authentication.getName());
        ex.setDecisionNote(request.note() != null ? request.note().trim() : null);
        ex.setDecidedAt(now);
        exceptionRepository.save(ex);

        String safeActor = PiiMaskingUtil.maskIdentifier(authentication.getName());
        String safeNote = ex.getDecisionNote() != null ? PiiMaskingUtil.maskText(ex.getDecisionNote()) : null;
        saveAudit(app, "EXCEPTION_" + nextStatus.name(),
                "Ngoại lệ " + ex.getDocType() + " được " + safeActor
                        + " chuyển sang " + nextStatus.name()
                        + (safeNote != null ? " — " + safeNote : ""),
                now);

        return ResponseEntity.ok(ex);
    }

    private void recordSecurityAudit(
            Application app,
            String action,
            Authentication authentication,
            String reasonCode,
            String message
    ) {
        String safeActor = authentication != null ? PiiMaskingUtil.maskIdentifier(authentication.getName()) : "anonymous";
        String safeTargetLender = app != null ? PiiMaskingUtil.maskText(LenderContextResolver.normalizeLenderId(app.getLenderId())) : "UNKNOWN";
        String details = PiiMaskingUtil.maskText(
                "reason=" + reasonCode
                        + ";actor=" + safeActor
                        + ";targetLender=" + safeTargetLender
                        + ";detail=" + message
        );
        log.warn("SECURITY_AUDIT {} {}", action, details);
        if (app != null) {
            try {
                saveAudit(app, action, details, Instant.now());
            } catch (RuntimeException ex) {
                log.warn("Could not persist {} audit log for {}", action, PiiMaskingUtil.maskText(app.getApplicationId()));
            }
        }
    }

    private void saveAudit(Application app, String action, String details, Instant createdAt) {
        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction(action);
        audit.setDetails(truncate(PiiMaskingUtil.maskText(details), AUDIT_DETAILS_MAX_LENGTH));
        audit.setCreatedAt(createdAt);
        audit.setApplication(app);
        auditLogRepository.save(audit);
    }

    private ResponseEntity<ProblemDetail> problemResponse(HttpStatus status, String title, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, PiiMaskingUtil.maskText(detail));
        problem.setTitle(title);
        problem.setProperty("code", code);
        return ResponseEntity.status(status).body(problem);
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