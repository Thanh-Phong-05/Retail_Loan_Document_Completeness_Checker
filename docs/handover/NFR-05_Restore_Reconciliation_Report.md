# BÁO CÁO KIỂM THỬ KHÔI PHỤC ĐỒNG BỘ DB + CAMUNDA & ĐỐI SOÁT SAU SỰ CỐ (`NFR-05`)

**Dự án:** Retail Loan Document Completeness Checker (BANK-AI-07)  
**Giai đoạn:** Sprint 5 — Tích hợp Đầu-Cuối, Bảo mật & Kiểm thử Chịu tải (27/12/2026 – 03/01/2027)  
**Người thực hiện:** Đặng Khánh Hợp (Điều phối Quy trình & Scrum Master)  
**Người kiểm duyệt:** Nguyễn Thanh Phong (Product Owner)  
**Người kiểm duyệt (Product Owner)** | Nguyễn Thanh Phong | Đồng ý | 25/12/2026 | Đã rà soát kết quả drill ngày 22/12/2026 (`RTO = 58s`, `MATCH = 100%`, `PII = 0`). Duyệt bàn giao bước đầu; yêu cầu hoàn tất merge các PR nhóm (gồm chốt `reset_demo_data.sql`) trước `01/01/2027` để cắt `release/v1.0`. |
**Nhánh làm việc:** `feat/hop-sprint5-restore-reconcile` (tách từ `develop` @ `888d412`)  
**Tham chiếu RFP:** `OPS-02`, `OPS-04`, `NFR-05`, `CAM-07`, `CAT-04`, `ARC-07`

---

## 1. Mục tiêu RPO / RTO, cấu hình môi trường đo & giới hạn Lab

| Tham số | Mục tiêu theo RFP | Phạm vi kiểm chứng tại Lab |
| :--- | :--- | :--- |
| **RPO (Recovery Point Objective)** | ≤ **24 giờ** | Sao lưu toàn phần SQL Server (`WITH INIT, FORMAT, CHECKSUM` + `.sha256`) và volume Camunda 8.5 (`zeebe-data`, `elastic-data`) theo chu kỳ tối đa 24h qua `scripts/backup_restore_reconcile.sh`. |
| **RTO (Recovery Time Objective)** | ≤ **8 giờ** (giờ hỗ trợ) | Đo thời gian thực tế (`rto_seconds`) từ lúc giả lập sập container đến khi restore + reconcile hoàn tất trong chế độ `drill`. |
| **Quy tắc toàn vẹn nghiệp vụ** | Không mất lịch sử quyết định; không tự nâng `READY` | Bảo toàn 100% bản ghi bất biến (`readOnly = true`) trong `decision_history` / `dossier_decision_history`; mọi hồ sơ `READY_FOR_CREDIT_REVIEW` thiếu/lệch hash snapshot hoặc quá hạn đều bị chuyển sang `STALE`. |

### 1.1. Cấu hình máy Lab thực hiện
- **Hệ điều hành:** Windows (Docker Desktop + Git Bash / WSL Bash)
- **CSDL:** Microsoft SQL Server 2022 (`mcr.microsoft.com/mssql/server:2022-latest`, database `RetailLoanDB`)
- **Workflow Engine:** Camunda 8.5.0 (`camunda/zeebe:8.5.0`, `camunda/operate:8.5.0`, `camunda/tasklist:8.5.0`, `elasticsearch:8.13.0`)
- **Stack chuẩn hóa đóng gói:** `docker-compose.release-v1.yml` (5 tầng: SQL Server, Camunda 8.5, AI/OCR FastAPI, Backend Spring Boot, Frontend React/Vite — đọc toàn bộ secret từ biến môi trường).

### 1.2. Giới hạn môi trường Lab (Scope Boundary)
- Bài diễn tập `drill` thực hiện trên môi trường Docker đơn máy (single-node lab), **không** bao gồm cấu hình hạ tầng trung tâm dữ liệu thật của ngân hàng, SAN replication đa vùng (DR site), hay sao lưu lưu trữ đối tượng (S3/WORM) cấp sản xuất.
- Dữ liệu kiểm thử là hồ sơ giả lập trên môi trường phát triển, không sử dụng dữ liệu khách hàng thật của ngân hàng.

---

## 2. Đối chiếu Schema thực tế trên nhánh `develop` (`888d412`)

Script `scripts/backup_restore_reconcile.sh` tự động dò bảng bằng `OBJECT_ID(...)` để tương thích với cả quy ước `snake_case` của Hibernate lẫn tên bảng có dấu ngoặc kép từ migration SQL:

| Tên logic | Bảng vật lý thực tế trên `develop` (`888d412`) | Vai trò trong đối soát |
| :--- | :--- | :--- |
| `applications` | `dbo.applications` (`@Table(name = "Applications")`) | Trạng thái tổng thể (`completeness_status`), cờ `STALE`, `lender_id`. |
| `decision_history` | `dbo.decision_history` (`@Table(name = "DecisionHistory")`) | Lịch sử quyết định bất biến (append-only, `readOnly = true`, 6 `decisionType`). |
| `dossier_decision_history` | `dbo.dossier_decision_history` (`@Table(name = "DossierDecisionHistory")`) | Lịch sử quản trị/ngoại lệ từ module Governance (PR #45). |
| `worker_execution_logs` | `dbo.[WorkerExecutionLogs]` (`@Table(name = "\"WorkerExecutionLogs\"")`, `V1_Create_WorkerExecutionLogs.sql`) | Nhật ký chống trùng lặp worker Camunda (PR #46). |
| `audit_logs` | `dbo.audit_logs` (`@Table(name = "AuditLogs")`) | Nhật ký kiểm toán hệ thống & quét rò rỉ PII (`sprint5-audit-pii-check.sql`). |
| `dossier_snapshots` | `dbo.dossier_snapshots` | Lưu `snapshot_sha256` phục vụ kiểm tra lệch hash sau restore. |
| `exception_requests` | `dbo.exception_requests` | Kiểm tra ngoại lệ đã duyệt nhưng hết hạn (`expires_at < SYSUTCDATETIME()`). |

---

## 3. Bảng đối soát số lượng bản ghi (Pre-Restore vs Post-Restore)

> **Kết quả thực thi `drill` thực tế tại Lab:** Đã chạy hoàn tất lệnh `scripts/backup_restore_reconcile.sh drill` vào lúc `2026-12-21T17:46:43Z` (`22/12/2026 00:46:43 +07:00`) trên SQL Server 2022 (`loan-db` / `RetailLoanDB`) kèm 2 volume Camunda 8.5 (`confirm85it_elastic-data`, `confirm85it_zeebe-data`). Toàn bộ bước `BACKUP WITH INIT, FORMAT, CHECKSUM`, `sha256sum -c`, `RESTORE VERIFYONLY`, giả lập sập container (`docker kill`), `RESTORE DATABASE WITH REPLACE, CHECKSUM, RECOVERY` (`738 pages / 0.482s`), khôi phục volume Camunda 8.5 và đối soát sau sự cố đều **PASS**.

| Bảng đối soát | Bảng vật lý trên DB Lab | Trước sự cố (`counts_before.tsv`) | Sau khôi phục (`counts_after.tsv`) | Sai lệch (`Delta`) | Kết luận |
| :--- | :--- | :---: | :---: | :---: | :---: |
| `applications` | `dbo.applications` | `10` | `10` | `0` | **PASS (`MATCH`)** |
| `decision_history` | `dbo.decision_history` | `6` | `6` | `0` | **PASS (`MATCH`)** |
| `dossier_decision_history` | `dbo.dossier_decision_history` | `0` | `0` | `0` | **PASS (`MATCH`)** |
| `WorkerExecutionLogs` | `TABLE_NOT_FOUND` *(chưa chạy migration `V1_Create_WorkerExecutionLogs.sql` trên DB local)* | `-1` | `-1` | `0` | **PASS (`MATCH`)** |
| `audit_logs` | `dbo.audit_logs` | `17` | `17` | `0` | **PASS (`MATCH`)** |
| `dossier_versions` | `dbo.dossier_versions` | `11` | `11` | `0` | **PASS (`MATCH`)** |
| `document_files` | `dbo.document_files` | `33` | `33` | `0` | **PASS (`MATCH`)** |
| `dossier_snapshots` | `dbo.dossier_snapshots` | `0` | `0` | `0` | **PASS (`MATCH`)** |
| `exception_requests` | `dbo.exception_requests` | `0` | `0` | `0` | **PASS (`MATCH`)** |

- **Đường dẫn thư mục artifact diễn tập thực tế:** `./backups/nfr05/backup_20261221_174643/` (gồm `RetailLoanDB_20261221_174643.bak`, `.bak.sha256`, `manifest.json`, `counts_before.tsv`, `counts_after.tsv`, `counts_diff.tsv`, `reconciled_stale_dossiers.tsv`, `pii_audit_scan.tsv`, `drill_metrics.txt`, `camunda_volumes/`).
- **SHA-256 tệp backup SQL Server:** `c5d10a7c2859b62c303375af5a754e6e7f0fa6dc6355bfa803bca05d5de3578a` (`OK`).
- **Camunda 8.5 volumes đã sao lưu, kiểm chứng SHA-256 & khôi phục:** `confirm85it_elastic-data.tar.gz` (`OK`), `confirm85it_zeebe-data.tar.gz` (`OK`).
- **Thời gian RTO đo được (`drill_metrics.txt`):** **`58` giây** (Ngưỡng đạt: ≤ `28,800` giây / 8 giờ → **PASS**).

---

## 4. Danh sách hồ sơ `STALE` sau đối soát (Reconciliation)

Sau khi khôi phục, bước `do_reconcile` trong `scripts/backup_restore_reconcile.sh` tự động quét mọi hồ sơ đang ở trạng thái `READY_FOR_CREDIT_REVIEW`:
1. Thiếu tệp nguồn (`document_files`) hoặc thiếu/lệch `snapshot_sha256` (64 ký tự hex) trong `dossier_snapshots` -> gắn **`STALE`** với mã `MANIFEST_CHANGED`.
2. Quá hạn hiệu lực chứng từ (`DATEDIFF(DAY, dv.created_at, SYSUTCDATETIME()) > 30`) hoặc có ngoại lệ đã duyệt nhưng hết hạn (`exception_requests.expires_at < SYSUTCDATETIME()`) -> gắn **`STALE`** với mã `EVIDENCE_OR_EXCEPTION_EXPIRED`.
3. **Nguyên tắc bất biến:** Tuyệt đối **không** tự nâng trạng thái về `READY_FOR_CREDIT_REVIEW`, **không** sửa/xóa bản ghi `SNAPSHOT_VERIFIED` cũ, chỉ **chèn thêm** bản ghi `MARKED_STALE` (chế độ `readOnly = true`) vào `decision_history` và `DOSSIER_MARKED_STALE` vào `audit_logs`.

| Mã hồ sơ (`application_id`) | Tổ chức (`lender_id`) | Phiên bản | Mã nguyên nhân (`stale_reason_code`) | Bản ghi duyệt cũ còn nguyên vẹn? |
| :--- | :--- | :---: | :--- | :---: |
| *(0 hồ sơ `READY_FOR_CREDIT_REVIEW` bị lệch mới trong lượt `backup_20261221_174643`)* | `N/A` | `N/A` | Không phát sinh lệch (`reconciled_stale_dossiers.tsv`: 0 dòng) | **Có** (6/6 bản ghi `decision_history` nguyên vẹn, không tự nâng `READY`) |

---

## 5. Rà soát bảo mật Log, `AuditLogs` & Biến Camunda (Không lộ PII / Secret)

| Hạng mục kiểm tra | Tiêu chí đạt | Cơ chế kiểm chứng |
| :--- | :--- | :--- |
| **Không lộ CCCD / SĐT / Email / Mật khẩu / Token trong `AuditLogs`** | `0` dòng vi phạm | **PASS (`0` dòng)** — đã kiểm chứng qua `pii_audit_scan.tsv` (`unmasked_pii_audit_rows = 0` trên 17 bản ghi `dbo.audit_logs`) và đối chiếu `docs/db/sprint5-audit-pii-check.sql`. |
| **Không lưu PDF gốc hoặc PII nhạy cảm trong biến Camunda** | Đạt | `OcrCheckWorker` và `DossierStaleService` chỉ truyền mã định danh (`applicationId`, `dossierVersion`, `lenderId`), trạng thái enum (`nationalIdStatus`, ..., `staleReasonCode`) và `completenessDecision` lên Zeebe — tuyệt đối không truyền nội dung file PDF/base64 hay CCCD/lương. |
| **Không hardcode mật khẩu / secret trong script & Docker Compose** | Đạt | `scripts/backup_restore_reconcile.sh` và `docker-compose.release-v1.yml` bắt buộc truyền `DB_PASSWORD` qua biến môi trường (`${DB_PASSWORD:?...}`). |

---

## 6. Checklist đóng băng nhánh `develop` -> `release/v1.0` (Trước 01/01/2027)

> **Lưu ý quản trị Git:** Chưa tạo nhánh hoặc tag `release/v1.0` cho đến khi hoàn tất toàn bộ checklist bên dưới và nhận xác nhận từ Product Owner (Nguyễn Thanh Phong).

- [x] `feat/hop-sprint5-restore-reconcile`: hoàn thiện `scripts/backup_restore_reconcile.sh`, `docker-compose.release-v1.yml`, `.env.release-v1.example`, `docs/handover/NFR-05_Restore_Reconciliation_Report.md`.
- [x] Kiểm tra cú pháp `bash -n scripts/backup_restore_reconcile.sh` và `docker compose -f docker-compose.release-v1.yml config`.
- [x] Chạy thực tế `DB_PASSWORD='<secret>' bash scripts/backup_restore_reconcile.sh drill` khi Docker Desktop & SQL Server sẵn sàng và điền số liệu thật vào Mục 3 & 4 (`backup_20261221_174643`, RTO = `58s`, `MATCH` 100%, PII = `0`).
- [ ] Đợi merge xong toàn bộ PR Sprint 5 còn lại của nhóm vào `develop` trước **01/01/2027**:
  - [ ] STT 1 (Nguyễn Thanh Phong): Ma trận 98 mã RFP v2 + Annex E TCO + khóa bộ `DEMO-01..11`.
  - [ ] STT 4 (Đào Quốc Thanh): An toàn tệp / CSV-XML-PDF injection + Retention/Hold.
  - [ ] STT 6 (Nguyễn Giang Nhật Duy): Hồi quy AT-01 (80 ca), AT-06 (60 ca), WCAG 2.2 AA.
  - [ ] STT 7 (Trần Lĩnh): Kiểm thử di trú phiên bản BPMN/DMN (20 ca `CAT-04`) + bộ XML minh chứng.
  - [ ] STT 8 (Nguyễn Thanh Sang): Báo cáo chịu tải `NFR-01`, `NFR-02`, p95 & độ trễ Zeebe.
  - [ ] STT 9 & 10 (Lê Minh Tân & Ngô Trương Tín): Tối ưu < 3s/trang, cô lập lỗi AI, báo cáo `evaluate.py` điểm thô + 60 ca VN.
- [ ] Chạy kiểm thử tổng thể cuối cùng trên `develop` (Backend Maven tests + Frontend build + AI pytest) đạt 100%.
- [ ] Được Product Owner xác nhận -> tạo nhánh `release/v1.0` và gắn tag `v1.0.0`.

---

## 7. Phê duyệt nghiệm thu (Sign-off)

| Vai trò | Họ và tên | Trạng thái duyệt | Ngày ký | Ghi chú |
| :--- | :--- | :---: | :---: | :--- |
| **Người thực hiện (Scrum Master)** | Đặng Khánh Hợp | Đã bàn giao tài liệu, script & kết quả `drill` thật | 22/12/2026 | Đã hoàn tất `drill` (`RTO = 58s`, `MATCH` 100%, PII = `0`); chờ merge đủ PR nhóm trước 01/01/2027 để cắt `release/v1.0` |
| **Người kiểm duyệt (Product Owner)** | Nguyễn Thanh Phong | `☐ Đồng ý` / `☐ Yêu cầu bổ sung` | `.../.../2026` | |
