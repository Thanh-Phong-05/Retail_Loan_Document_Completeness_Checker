# RUNBOOK VẬN HÀNH, TRIỂN KHAI SẠCH & DỰ PHÒNG DEMO (`release/v1.0`)

- **Dự án:** Retail Loan Document Completeness Checker (BANK-AI-07)
- **Quy ước Git phát hành:** Nhánh phát hành `release/v1.0` | Tag nghiệm thu `<TAG_RELEASE_V1>` *(ví dụ `v1.0.0`)* | Commit SHA `<COMMIT_SHA_RELEASE_V1>`
- **Người thực hiện:** Đặng Khánh Hợp (Điều phối Quy trình & Scrum Master)
- **Người kiểm duyệt:** Nguyễn Thanh Phong (Product Owner)
- **Mốc báo cáo / Demo chính thức:** `10/01/2027`
- **Tham chiếu RFP:** `ARC-07`, `DEL-05`, `OPS-02`, `OPS-03`

> **Lưu ý:** Các placeholder `<COMMIT_SHA_RELEASE_V1>` và `<TAG_RELEASE_V1>` sẽ được điền SHA/tag thật ngay sau khi hoàn tất Feature Freeze và cắt chính thức `release/v1.0`.

---

## 1. Bảng biến môi trường chuẩn (`.env.release-v1`) & Chính sách `JPA_DDL_AUTO`

Sao chép từ `.env.release-v1.example` sang `.env.release-v1` tại máy triển khai (**TUYỆT ĐỐI KHÔNG** commit `.env.release-v1` lên Git). Mọi lệnh `docker compose` bên dưới đều bắt buộc kèm cờ `--env-file .env.release-v1`.

| Biến môi trường | Giá trị mẫu / Mặc định | Bắt buộc | Vai trò |
| :--- | :--- | :---: | :--- |
| `DB_PASSWORD` | `<NHAP_MAT_KHAU_SA_MANH>` | **Có** | Mật khẩu SA SQL Server (Compose chặn khởi động nếu thiếu) |
| `DB_NAME` | `RetailLoanDB` | Có | Tên CSDL nghiệp vụ |
| `DB_USERNAME` | `sa` | Có | Tài khoản kết nối SQL Server |
| `JPA_DDL_AUTO` | `update` *(khởi tạo lần đầu)* → `validate` *(sau migration)* | Có | Chính sách khóa schema Hibernate |
| `SQLSERVER_PORT` | `1433` | Tùy chọn | Cổng SQL Server |
| `CAMUNDA_GRPC_PORT` | `26500` | Tùy chọn | Cổng Zeebe gRPC Gateway |
| `CAMUNDA_REST_PORT` | `8088` | Tùy chọn | Cổng Zeebe REST API |
| `CAMUNDA_MONITOR_PORT` | `9600` | Tùy chọn | Cổng Zeebe health/readiness |
| `CAMUNDA_OPERATE_PORT` | `8081` | Tùy chọn | Cổng Camunda Operate UI |
| `CAMUNDA_TASKLIST_PORT` | `8082` | Tùy chọn | Cổng Camunda Tasklist UI |
| `AI_SERVICE_PORT` | `8000` | Tùy chọn | Cổng FastAPI AI/OCR |
| `APP_INTAKE_CLAMD_PORT` | `3310` | **Có** | Cổng ClamAV `clamd` loopback (PR #51; mặc định `0` sẽ chặn upload `503 SCAN_UNAVAILABLE`) |
| `APP_INTAKE_SCAN_TIMEOUT_MS` | `5000` | Có | Timeout quét tệp qua ClamD INSTREAM (1–30000 ms) |
| `BACKEND_PORT` | `8080` | Tùy chọn | Cổng Spring Boot Backend |
| `APP_EVIDENCE_EXPORT_POLICY_BINDING` | Để trống | Theo chính sách | Xem [hướng dẫn gói 1.3](EVIDENCE_ZIP_1_3.md) trước khi tiếp nhận hồ sơ. Không đặt mã thử trong môi trường thật. |
| `FRONTEND_PORT` | `5173` | Tùy chọn | Cổng Vite/React Portal |
| `CAMUNDA_ENABLED` | `true` | Có | Bật tích hợp Zeebe & `OcrCheckWorker` |
| `CAMUNDA_DEPLOY_WORKFLOW` | `true` | Có | Tự deploy BPMN/DMN khi khởi động Backend |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173,http://localhost:3000` | Có | Origin hợp lệ cho Frontend |
| `VITE_API_BASE_URL` | `http://localhost:8080` | Có | URL Backend cho Frontend |
| `VITE_USE_MOCK_API` | `false` | Khuyến nghị | Đảm bảo Frontend gọi API thật, không chạy mock |

> **Chính sách `JPA_DDL_AUTO`:** Giá trị `update` **chỉ** dùng khi khởi tạo DB lab sạch lần đầu. Sau khi đã chạy đầy đủ migration SQL (`V1_Create_WorkerExecutionLogs.sql` → `V7_ManifestPolicyVersion.sql`, `docs/db/*.sql`) và seed chuẩn trên `release/v1.0`, **bắt buộc** chuyển về `JPA_DDL_AUTO=validate` để ngăn Hibernate tự ý thay đổi schema ngoài ý muốn.

---

## 2. Thứ tự khởi động 5 tầng + ClamAV & Lưu ý `dbo.WorkerExecutionLogs`

File `docker-compose.release-v1.yml` khai báo `depends_on: condition: service_healthy` theo đúng thứ tự:

1. **Tầng 1 — SQL Server (`rl-v1-sqlserver`):** Khởi động trước, tạo DB `RetailLoanDB` trên volume sạch và chạy đủ migration `V1_Create_WorkerExecutionLogs.sql`, `V2_EvidenceRetention.sql`, `V3_IntakeInventory.sql`, `V4_UploadRequestId.sql`, `V5_FieldRevision.sql`, `V6_EvidenceTraceability.sql`, `V7_ManifestPolicyVersion.sql`.
2. **Tầng 2 — Camunda 8.5.0:** `rl-v1-elasticsearch` → `rl-v1-zeebe` → `rl-v1-operate` & `rl-v1-tasklist`.
3. **Tầng 3 — AI/OCR (`rl-v1-ai-service`) & ClamAV (`rl-v1-clamav`):**
   - `rl-v1-clamav` giữ volume định nghĩa virus `clamav-data` và chia sẻ network namespace với `rl-v1-backend` (`network_mode: "service:clamav"`) để `ClamAvDocumentScanner` kết nối đúng qua loopback `127.0.0.1:3310` theo đặc tả PR #51.
4. **Tầng 4 — Backend Spring Boot (`rl-v1-backend`):** Chỉ khởi chạy khi `sqlserver`, `zeebe`, `ai-service` và `clamav` đều `healthy`.
5. **Tầng 5 — Frontend React/Vite (`rl-v1-frontend`):** Chỉ khởi chạy khi `backend` `healthy`.

> **Lưu ý `dbo.WorkerExecutionLogs` (`TABLE_NOT_FOUND`):** Bảng `dbo.WorkerExecutionLogs` sử dụng tên PascalCase có dấu ngoặc kép từ `database/scripts/V1_Create_WorkerExecutionLogs.sql`. Nếu chưa chạy script này trên DB sạch trước khi diễn tập `NFR-05`, `scripts/backup_restore_reconcile.sh` sẽ báo `worker_execution_logs = TABLE_NOT_FOUND (-1 / -1 MATCH)` thay vì đếm số bản ghi thực.

### [PowerShell — Windows] Khởi tạo Tầng 1, chạy migration V1→V7 & bật toàn bộ stack
```powershell
docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml up -d sqlserver
$env:DB_PASSWORD = "<MAT_KHAU_SA_TRONG_ENV>"
docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -C -Q "IF DB_ID(N'RetailLoanDB') IS NULL CREATE DATABASE RetailLoanDB;"
Get-Content database/scripts/V1_Create_WorkerExecutionLogs.sql | docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C
Get-Content database/scripts/V2_EvidenceRetention.sql | docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C
Get-Content database/scripts/V3_IntakeInventory.sql | docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C
Get-Content database/scripts/V4_UploadRequestId.sql | docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C
Get-Content database/scripts/V5_FieldRevision.sql | docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C -b
Get-Content database/scripts/V6_EvidenceTraceability.sql | docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C -b
if ($LASTEXITCODE -ne 0) { throw "V6 migration failed" }
Get-Content database/scripts/V7_ManifestPolicyVersion.sql | docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C -b
if ($LASTEXITCODE -ne 0) { throw "V7 migration failed" }
docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml up -d
```

### [Bash — Git Bash / WSL / Linux] Khởi tạo Tầng 1, chạy migration V1→V7 & bật toàn bộ stack
```bash
export MSYS_NO_PATHCONV=1
export DB_PASSWORD='<MAT_KHAU_SA_TRONG_ENV>'
docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml up -d sqlserver
docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$DB_PASSWORD" -C -Q "IF DB_ID(N'RetailLoanDB') IS NULL CREATE DATABASE RetailLoanDB;"
for f in V1_Create_WorkerExecutionLogs.sql V2_EvidenceRetention.sql V3_IntakeInventory.sql V4_UploadRequestId.sql V5_FieldRevision.sql V6_EvidenceTraceability.sql V7_ManifestPolicyVersion.sql; do
  docker exec -i rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$DB_PASSWORD" -d RetailLoanDB -C -b < "database/scripts/$f" || exit 1
done
docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml up -d
```

---

## 3. Lệnh kiểm tra Healthcheck toàn bộ các tầng

### [PowerShell — Windows]
```powershell
docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml ps
docker exec rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C -Q "SELECT DB_NAME() AS db, OBJECT_ID(N'dbo.WorkerExecutionLogs', N'U') AS worker_log_obj;"
docker exec rl-v1-clamav /usr/local/bin/clamdcheck.sh
Invoke-RestMethod http://localhost:9600/ready
Invoke-RestMethod http://localhost:8081/actuator/health/readiness
Invoke-RestMethod http://localhost:8082/actuator/health/readiness
Invoke-RestMethod http://localhost:8000/openapi.json | Select-Object -ExpandProperty info
Invoke-WebRequest http://localhost:8080/api/v1/dossiers -UseBasicParsing | Select-Object StatusCode
Invoke-WebRequest http://localhost:5173 -UseBasicParsing | Select-Object StatusCode
```

### [Bash — Git Bash / WSL / Linux]
```bash
export MSYS_NO_PATHCONV=1
docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml ps
docker exec rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$DB_PASSWORD" -d RetailLoanDB -C -Q "SELECT DB_NAME() AS db, OBJECT_ID(N'dbo.WorkerExecutionLogs', N'U') AS worker_log_obj;"
docker exec rl-v1-clamav /usr/local/bin/clamdcheck.sh
curl -fsS http://localhost:9600/ready && echo ''
curl -fsS http://localhost:8081/actuator/health/readiness && echo ''
curl -fsS http://localhost:8082/actuator/health/readiness && echo ''
curl -fsS http://localhost:8000/openapi.json >/dev/null && echo 'AI_OK'
curl -fsS -o /dev/null -w '%{http_code}\n' http://localhost:8080/api/v1/dossiers
curl -fsS -o /dev/null -w '%{http_code}\n' http://localhost:5173
```

---

## 4. Checklist dự phòng sự cố Demo (`10/01/2027`)

### 4.1. Chuẩn bị trước giờ Demo (T-24h và T-2h)
- [ ] **Máy chính + Máy phụ (Hot Standby):** Cả 2 máy cùng checkout đúng nhánh `release/v1.0` (hoặc tag `<TAG_RELEASE_V1>`), chạy khởi động 1 lần để pre-warm toàn bộ volume cache (`maven-repo`, `frontend-node-modules`, `clamav-data`, gói Python `ai/requirements.txt`).
- [ ] **Dự phòng Docker Images Offline ra USB** *(không chạy `docker compose down -v` khi hội trường mất mạng)*:
  ```powershell
  docker save -o rl-v1-images.tar mcr.microsoft.com/mssql/server:2022-latest docker.elastic.co/elasticsearch/elasticsearch:8.13.0 camunda/zeebe:8.5.0 camunda/operate:8.5.0 camunda/tasklist:8.5.0 clamav/clamav:latest python:3.11-slim eclipse-temurin:17-jdk node:20-alpine
  ```
- [ ] **Chốt Golden Snapshot sạch trước giờ G:**
  - `[Bash]`: `DB_CONTAINER=rl-v1-sqlserver DB_PASSWORD='<MAT_KHAU_SA>' bash scripts/backup_restore_reconcile.sh backup`
  - `[PowerShell]`: `$env:DB_CONTAINER="rl-v1-sqlserver"; $env:DB_PASSWORD="<MAT_KHAU_SA>"; & 'C:\Program Files\Git\bin\bash.exe' scripts/backup_restore_reconcile.sh backup`
- [ ] **Tài nguyên RAM WSL2:** Máy demo ≥ `16 GB` RAM (cấp tối thiểu `8–10 GB` cho Docker Desktop WSL2) để chạy ổn định SQL Server + Camunda 8.5 + ClamAV đồng thời.
- [ ] **Video quay dự phòng (Plan C):** Bộ video MP4 Full HD trọn bộ `DEMO-01..DEMO-11` từ Lê Minh Đức lưu sẵn trên máy + USB.

### 4.2. Kịch bản xử lý nhanh sự cố trong lúc Demo
| Sự cố | Dấu hiệu | Hành động xử lý nhanh (≤ 60 giây) |
| :--- | :--- | :--- |
| **Mất mạng Internet tại hội trường** | Không tải được gói Maven / npm / pip / ClamAV DB | **KHÔNG** chạy `down -v` hay build lại. Chỉ khởi động container/volume đã pre-warm: `docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml start` |
| **Lỗi AI/OCR timeout hoặc crash** | `rl-v1-ai-service` không phản hồi cổng `8000` | Chuyển sang kịch bản **DEMO-10 (Degraded Mode / Manual Fallback `OPS-01`)** để cán bộ rà soát & xác nhận thủ công trên PDF gốc. Khởi động lại AI: `docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml restart ai-service` |
| **Lỗi ClamAV (`503 SCAN_UNAVAILABLE`)** | Upload bị chặn báo *"Chưa có kết quả quét"* | Kiểm tra `docker exec rl-v1-clamav /usr/local/bin/clamdcheck.sh` và khởi động lại: `docker compose --env-file .env.release-v1 -f docker-compose.release-v1.yml restart clamav backend` |
| **Lỗi Camunda 8.5 / tràn RAM Docker** | `zeebe`/`elasticsearch` treo hoặc Docker API trả `500` | Chuyển ngay sang **máy phụ**. Nếu xử lý tại chỗ: chạy `wsl --shutdown`, mở lại Docker Desktop, hoặc đặt `CAMUNDA_ENABLED=false` để demo UI/STALE/Audit/Export ở chế độ Standalone. |
| **Dữ liệu demo bị sửa bẩn giữa các lượt** | Hồ sơ `DEMO-01..11` đã đổi trạng thái | Chạy `database/scripts/reset_demo_data.sql` *(đã chuẩn hóa schema ở PR #56)* **HOẶC** khôi phục trực tiếp từ Golden Snapshot: `bash scripts/backup_restore_reconcile.sh restore <thu_muc_backup_sach>` *(~58 giây theo đo đạc `NFR-05`)*. |

### 4.3. Xác minh bắt buộc sau khi `restore` snapshot (Post-Restore Verification)

#### [PowerShell — Windows]
```powershell
$bdir = "./backups/nfr05/<backup_YYYYMMDD_HHMMSS>"
docker exec rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$env:DB_PASSWORD" -d RetailLoanDB -C -Q "SELECT OBJECT_ID(N'dbo.WorkerExecutionLogs', N'U') AS worker_log_id; SELECT 'applications' AS tbl, COUNT(*) AS cnt FROM dbo.applications UNION ALL SELECT 'decision_history', COUNT(*) FROM dbo.decision_history UNION ALL SELECT 'dossier_decision_history', COUNT(*) FROM dbo.dossier_decision_history UNION ALL SELECT 'audit_logs', COUNT(*) FROM dbo.audit_logs UNION ALL SELECT 'dossier_versions', COUNT(*) FROM dbo.dossier_versions UNION ALL SELECT 'document_files', COUNT(*) FROM dbo.document_files;"
Get-Content "$bdir/counts_diff.tsv"
Get-Content "$bdir/pii_audit_scan.tsv"
```

#### [Bash — Git Bash / WSL / Linux]
```bash
export MSYS_NO_PATHCONV=1
BDIR='./backups/nfr05/<backup_YYYYMMDD_HHMMSS>'
docker exec rl-v1-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$DB_PASSWORD" -d RetailLoanDB -C -Q "SELECT OBJECT_ID(N'dbo.WorkerExecutionLogs', N'U') AS worker_log_id; SELECT 'applications' AS tbl, COUNT(*) AS cnt FROM dbo.applications UNION ALL SELECT 'decision_history', COUNT(*) FROM dbo.decision_history UNION ALL SELECT 'dossier_decision_history', COUNT(*) FROM dbo.dossier_decision_history UNION ALL SELECT 'audit_logs', COUNT(*) FROM dbo.audit_logs UNION ALL SELECT 'dossier_versions', COUNT(*) FROM dbo.dossier_versions UNION ALL SELECT 'document_files', COUNT(*) FROM dbo.document_files;"
cat "$BDIR/counts_diff.tsv"
cat "$BDIR/pii_audit_scan.tsv"
```

- **Tiêu chí PASS:** `worker_log_id IS NOT NULL`, toàn bộ bảng trong `counts_diff.tsv` báo `MATCH`, và `pii_audit_scan.tsv` = `0`.
