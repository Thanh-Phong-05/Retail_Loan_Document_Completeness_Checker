# Ma trận Đối chiếu Tuân thủ RFP (Requirement Traceability Matrix)

Tài liệu đối chiếu: `UNIT_Vietnam_Retail_Loan_Document_Completeness_Checker_RFP.pdf` (Mục 13 — Bidder response and evaluation)  
Phạm vi: Pilot 1 sản phẩm vay tiêu dùng tín chấp theo lương (`UNSECURED_SALARIED_LOAN`) tại giai đoạn tiếp nhận hồ sơ (*application intake*).

> **Chú giải trạng thái:**
> - **Comply**: Đã triển khai đầy đủ trong source code & có kiểm thử chứng minh.
> - **Partial**: Đã có khung lõi hoạt động, một số phần nâng cao thuộc giai đoạn vận hành pilot thật tại ngân hàng (SSO/MFA của ngân hàng, 400 hồ sơ thực tế, bản quyền Camunda thương mại).
> - **Out of Pilot Scope (Option)**: Tùy chọn ngoài phạm vi core theo RFP (ghi ngược LOS trực tiếp, tài sản bảo đảm, tự động gửi tin nhắn khách hàng).

---

## 1. Camunda 8 Orchestration (`CAM 01–08`, `CAT 01–06`)

| Mã RFP | Yêu cầu trọng tâm | Trạng thái | Bằng chứng thiết kế, mã nguồn & kiểm thử |
|---|---|---|---|
| **CAM 01** | Executable BPMN trên Camunda 8 (intake, OCR, DMN, User Task `Staff Review`) | **Comply** | `workflow/retail_loan_process.bpmn`, `CamundaWorkflowDeployer.java`, `ZeebeDossierProcessStarter.java`, `Camunda85UserTaskClient.java` |
| **CAM 02** | Camunda DMN phân phiên bản cho luật đánh giá tính đầy đủ | **Comply** | `workflow/retail_loan_completeness.dmn`, `workflow/DMN_Test_Results.md`, `CamundaWorkflowDeployerIT.java` |
| **CAM 03** | Worker an toàn, bounded retry, idempotent, không nhầm 1 atomic tx với engine | **Comply** | `OcrCheckWorker.java`, `OcrCheckWorkerTest.java`, `DurableConfirmCoordinator.java` |
| **CAM 04** | Domain DB giữ bằng chứng & quyết định; Camunda giữ vị trí điều phối; Outbox/Correlation | **Comply** | `WorkflowCorrelation.java`, `ConfirmOperation.java`, `ConfirmRecoveryScheduling.java`, `DurableConfirmFlowTests.java` |
| **CAM 05** | Kiểm soát quyền, phiên bản & Maker-Checker ở tầng ứng dụng trên mọi API hoàn tất | **Comply** | `ConfirmAuthorizationService.java`, `ConfirmEligibilityService.java`, `DossierExceptionController.java` (chặn tự duyệt `SELF_APPROVAL_DENIED`) |
| **CAM 06** | File gốc & PII nằm ở domain store, biến workflow chỉ chứa ID/version tối giản | **Comply** | `ZeebeDossierProcessStarter.java` (chỉ truyền `applicationId`, `dossierVersion`), `FileStorageService.java` |
| **CAM 07** | Bàn giao 1 nguồn BPMN/DMN XML chuẩn, workers, tests, docker compose & runbook | **Comply** | `workflow/`, `docs/testing/confirm-camunda85.compose.yaml`, `docs/RUNBOOK_AND_DEMO_SCENARIO.md` |
| **CAM 08** | Công bố phiên bản Camunda 8.5, cấu hình Self-Managed | **Partial** | Đã khóa version Camunda `8.5.0` Self-Managed trong compose; phần báo giá license thương mại lập riêng theo gói thầu. |
| **CAT 01–04** | Kiểm thử runtime, redelivery/idempotency, authority denial, recovery | **Comply** | `DurableConfirmCamundaIT.java`, `DurableConfirmSqlServerIT.java`, `ConfirmSecurityTests.java`, `ConfirmTransactionTests.java` |
| **CAT 05–06** | Tải workload & Usable Exit (export hồ sơ + BPMN/DMN) | **Partial** | Đã có `GET /api/v1/dossiers/{id}/export` (JSON/PDF) và xuất BPMN/DMN; benchmark tải 33 hồ sơ/giờ cần chạy trên hạ tầng pilot. |

---

## 2. Tiếp nhận hồ sơ & Kiểm kê chứng từ (`DOC 01–08`)

| Mã RFP | Yêu cầu trọng tâm | Trạng thái | Bằng chứng mã nguồn & kiểm thử |
|---|---|---|---|
| **DOC 01** | Gắn chặt file với `applicationId`, `version`, `ownerSubject`, chặn truy cập chéo server-side | **Comply** | `DossierPersistenceService.java`, `DossierFileAuthorizationService.java`, `PersistedDossierFileScope.java`, `DossierFileOwnershipTests.java` |
| **DOC 02** | Lưu `fileId`, `SHA-256`, thời gian nhận, số trang, trạng thái ingestion | **Comply** | `DocumentFile.java`, `FileStorageService.java`, `DossierPersistenceServiceTest.java` |
| **DOC 03** | Kiểm tra định dạng PDF/JPG/PNG, giới hạn dung lượng/số file | **Comply** | `FileStorageService.java`, `FileStorageServiceTests.java` (`10MB/file`, `<=20 files`) |
| **DOC 04–05** | Giữ nguyên file gốc, liên kết `pageAnchor`, kiểm tra độ mờ/thiếu mặt sau/chữ ký | **Comply** | `ai/extractor/id_card_checker.py`, `image_quality_checker.py`, `statement_checker.py`, `DocumentPreviewCanvas.jsx` |
| **DOC 06** | Quản lý phiên bản `v1 -> v2`, không xóa phiên bản cũ, làm hết hạn readiness cũ | **Comply** | `DossierVersion.java`, `DossierPersistenceService.java` (`READINESS_INVALIDATED_STALE`) |
| **DOC 07–08** | Giới hạn dữ liệu trích xuất đúng phạm vi, không phân tích giao dịch chi tiêu | **Comply** | `ai/classifier/statement_contract_checker.py` (chỉ kiểm tra kỳ 3 tháng liên tiếp, không đọc chi tiêu cá nhân) |

---

## 3. Checklist, AI & Rà soát con người (`CHK 01–05`, `INT 01–03`, `REV 01–05`)

| Mã RFP | Yêu cầu trọng tâm | Trạng thái | Bằng chứng mã nguồn & kiểm thử |
|---|---|---|---|
| **CHK 01–04** | Luật quyết định rõ ràng cho 4 nhóm chứng từ, không dùng % hoàn thành để auto-pass | **Comply** | `workflow/retail_loan_completeness.dmn`, `ConfirmEligibilityService.java`, `OcrResultPersistenceService.java` |
| **CHK 05** | Biến thể hạn mức vay nhỏ cấu hình sau khi ngân hàng phê duyệt pháp lý | **Partial** | Cấu trúc `productType` + `policyVersion` đã tách riêng; nhánh hạn mức chờ bảng chính sách ký duyệt của ngân hàng tại G0/G1. |
| **INT 01–03** | Phân loại 4 nhóm tài liệu, gắn `pageAnchor`, báo lỗi thiếu/mờ/thiếu chữ ký | **Comply** | `ai/classifier/classifier.py`, `ai/classifier/tests/`, `OcrCheckWorker.java` |
| **REV 01 & REV 03** | Review Workspace hiển thị PDF theo trang, phân biệt *AI đề xuất* vs *Cán bộ duyệt*, cho sửa loại & ghi chú | **Comply** | `ReviewWorkspacePage.jsx`, `PATCH /api/v1/dossiers/{id}/files/{fileId}/review`, `DocumentFile.java` (giữ nguyên kết quả AI gốc) |
| **REV 02** | Phân quyền `OFFICER` vs `REVIEWER`, không tự động phê duyệt không qua người, chặn tự duyệt ngoại lệ | **Comply** | `workflow/retail_loan_process.bpmn` (luôn đi qua `Staff Review`), `ConfirmAuthorizationService.java`, `DossierExceptionController.java` |
| **REV 04** | Xác nhận gắn chặt version/hash; có bản mới chuyển `STALE`, giữ lịch sử xác nhận cũ | **Comply** | `DossierPersistenceService.java` (`readinessStale`, `READINESS_INVALIDATED_STALE`), `ConfirmOperation.java`, `ReviewWorkspacePage.jsx` |
| **REV 05** | Quản lý ngoại lệ có cơ sở, phạm vi, hạn hiệu lực; cấm miễn giảm nghĩa vụ pháp lý (CCCD) | **Comply** | `DossierException.java`, `DossierExceptionController.java` (`STATUTORY_OBLIGATION_NON_WAIVABLE`, `EXPIRED`) |

---

## 4. Kiến trúc, Bảo mật, Bản địa hóa VN & Nghiệm thu (`ARC`, `SEC`, `VN`, `AT`)

| Mã RFP | Yêu cầu trọng tâm | Trạng thái | Bằng chứng mã nguồn & kiểm thử |
|---|---|---|---|
| **ARC 01** | Controlled Manifest Import (JSON + files), kiểm tra khớp `expectedFileCount` | **Comply** | `ManifestImportController.java` (`POST /api/v1/dossiers/import-manifest`, `INCOMPLETE_MANIFEST_BATCH`) |
| **ARC 02–04** | Xử lý bền vững, tách luật xác định khỏi AI xác suất, ghi rõ chế độ `FROZEN_SNAPSHOT` | **Comply** | `DurableConfirmCoordinator.java`, `DatabaseConfirmReviewFactsSource.java`, `exportMetadata.mode = FROZEN_SNAPSHOT` |
| **ARC 05** | Export gói bằng chứng JSON + báo cáo in PDF kèm disclaimer pháp lý | **Comply** | `GET /api/v1/dossiers/{id}/export`, `ReviewWorkspacePage.jsx` (**Xuất JSON** / **In PDF**) |
| **ARC 06** | Ghi ngược LOS trực tiếp | **Out of Pilot Scope** | Tùy chọn ngoài core theo RFP; hệ thống không tự ghi trạng thái phê duyệt/giải ngân vào LOS. |
| **SEC 01 & SEC 03** | Lưu tài khoản DB mã hóa BCrypt, che CCCD trong log/export (`PiiMaskingUtil`), Blob Auth PDF | **Comply** | `AppUser.java`, `DatabaseUserDetailsService.java`, `PiiMaskingUtil.java`, `apiAuthentication.js`, `apiAuthentication.test.js` |
| **VN 01–04** | Hỗ trợ đầy đủ Unicode tiếng Việt (`NVARCHAR`), tách bạch *có file / đọc được / đủ kỳ / xác thực thật-giả* | **Comply** | `@Nationalized` trên toàn bộ cột tiếng Việt, `docs/db/fix-unicode-nvarchar-columns.sql`, `DISCLAIMER_TEXT` |
| **AT 01–07 / VN 07** | Bộ kiểm thử tự động (Java, Python, JS) + bộ dữ liệu mẫu 4 kịch bản chuẩn/lỗi | **Partial** | Đã có 25+ bộ test Java, 3 bộ pytest AI, 6 test FE, 4 bộ hồ sơ `docs/test-dataset/`; bộ 400 hồ sơ holdout & 30 ngày shadow thực hiện tại pha Pilot G0–G3. |
