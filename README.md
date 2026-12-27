# Retail Loan Document Completeness Checker

UNIT02-87 file access integration: see the [PO policy, ownership migration and viewer handoff](docs/testing/UNIT02-87-po-handoff.md). CUSTOMER file ownership is enforced at the backend; the group's shared CUSTOMER account provider remains an integration prerequisite.

A backend service for organizing retail loan application documents, validating dossier completeness, identifying missing or invalid files, and determining credit review readiness. Supports standalone REST API execution and workflow orchestration with Camunda 8.

## 1. Tech Stack

- Language & Framework: Java 17, Spring Boot
- Database: Microsoft SQL Server
- Workflow Engine: Camunda Platform 8.5.0
- Build & Testing: Maven Wrapper, JUnit 5, H2 Database

## 2. Prerequisites

- JDK 17 or higher
- Microsoft SQL Server on port 1433 and SSMS
- Git
- Docker & Docker Compose for Camunda 8.5 integration

## 3. Database Setup & Configuration

### Step 1: Create the SQL Server Database

Open SSMS, connect to 127.0.0.1:1433, and run:

    CREATE DATABASE RetailLoanDB;
    GO

Hibernate automatically creates and updates tables on startup using JPA_DDL_AUTO=update. Baseline SQL scripts are available in docs/db/.

### Step 2: Environment Variables

Default values are configured in src/main/resources/application.properties and can be overridden via environment variables:

| Environment Variable | Default Value | Description |
| :--- | :--- | :--- |
| DB_URL | jdbc:sqlserver://127.0.0.1:1433;databaseName=RetailLoanDB;encrypt=false;trustServerCertificate=true | SQL Server JDBC URL |
| DB_USERNAME | sa | SQL Server username |
| DB_PASSWORD | Unit123! | SQL Server password |
| JPA_DDL_AUTO | update | Hibernate DDL mode |
| CORS_ALLOWED_ORIGINS | http://localhost:5173 | Allowed frontend CORS origin |
| APP_STORAGE_LOCATION | uploads | Local upload storage directory |
| APP_INTAKE_CLAMD_PORT | 0 | Local ClamD TCP port. Uploads return 503 until configured. |
| APP_INTAKE_SCAN_TIMEOUT_MS | 5000 | Maximum scan time per file in milliseconds |
| CAMUNDA_ENABLED | false | Enable or disable Camunda Zeebe integration |
| CAMUNDA_DEPLOY_WORKFLOW | false | Deploy the packaged loan BPMN and DMN at startup |
| CAMUNDA_PROCESS_ID | retail-loan-document-completeness | Target BPMN process ID |
| CAMUNDA_CONFIRM_ELEMENT_ID | Activity_0462f5z | BPMN User Task element ID for confirm |
| CAMUNDA_GRPC_ADDRESS | http://127.0.0.1:26500 | Zeebe Gateway gRPC address |
| CAMUNDA_REST_ADDRESS | http://127.0.0.1:8088 | Zeebe REST API address |
| CAMUNDA_OPERATE_ADDRESS | http://127.0.0.1:8081 | Camunda Operate URL |
| CAMUNDA_TASKLIST_ADDRESS | http://127.0.0.1:8082 | Camunda Tasklist URL |

## 4. Getting Started

### Step 1: Clone the Repository

    git clone https://github.com/Thanh-Phong-05/Retail_Loan_Document_Completeness_Checker.git
    cd Retail_Loan_Document_Completeness_Checker

### Step 2: Run the Backend

For an existing SQL Server database, apply [V2](database/scripts/V2_EvidenceRetention.sql), [V3](database/scripts/V3_IntakeInventory.sql), [V4](database/scripts/V4_UploadRequestId.sql), [V5](database/scripts/V5_FieldRevision.sql), [V6](database/scripts/V6_EvidenceTraceability.sql) and [V7](database/scripts/V7_ManifestPolicyVersion.sql) in order before deploying. For a fresh Hibernate-created schema, apply the same scripts after table creation and before serving requests. V4 adds a filtered unique index for upload retries. V5 adds a nullable field_revision column. Existing decisions start at revision 1 and unverified fields at 0. V6 stores the intake policy mapping, reviewer page and review audit reference. V7 stores a nullable digest of the manifest policy version for detecting changes. See [Evidence ZIP 1.3](docs/handover/EVIDENCE_ZIP_1_3.md).

Run ClamD on the same loopback interface as Spring. Set the port to the one configured for your local daemon, for example `$env:APP_INTAKE_CLAMD_PORT = "3310"`. Check the [intake setup and test guide](docs/testing/Sprint5-safe-intake.md) before uploading files.

#### Option A: Standalone Mode

Runs directly with SQL Server on port 8080 with app.camunda.enabled=false:

    ./mvnw spring-boot:run

#### Option B: Integrated Mode with Camunda 8.5

Start the isolated Camunda 8.5 services (do not use the legacy 8.2 root Compose stack):

    docker compose -p confirm85it -f docs/testing/confirm-camunda85.compose.yaml up -d

In PowerShell, enable Camunda and automatic deployment of the checked-in BPMN/DMN:

    $env:CAMUNDA_ENABLED = "true"
    $env:CAMUNDA_DEPLOY_WORKFLOW = "true"
    $env:CAMUNDA_GRPC_ADDRESS = "http://127.0.0.1:27500"
    $env:CAMUNDA_REST_ADDRESS = "http://127.0.0.1:18088"
    $env:CAMUNDA_OPERATE_ADDRESS = "http://127.0.0.1:18091"
    $env:CAMUNDA_TASKLIST_ADDRESS = "http://127.0.0.1:18092"
    .\mvnw.cmd spring-boot:run

Start the FastAPI OCR service separately with `python -m ai.classifier.app`. The Vite frontend uses the backend by default. Set `VITE_USE_MOCK_API=true` only to browse sample data. Uploading files requires the backend and a working scanner.

The backend runs at http://localhost:8080. Each Camunda-enabled startup with `CAMUNDA_DEPLOY_WORKFLOW=true` deploys `workflow/retail_loan_process.bpmn` and `workflow/retail_loan_completeness.dmn`.

## 5. Authentication & API Endpoints

### Local Basic Auth Accounts

- Reviewer: reviewer / reviewer123
- Officer: officer / officer123

### Core Endpoints

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| POST | /api/v1/dossiers/upload | Create a loan dossier and upload documents |
| POST | /api/v1/dossiers/upload-inventory | Submit a batch with a receipt and optional retry key |
| GET | /api/v1/dossiers | List visible dossiers. Optional zero-based page and size from 1 to 100 |
| GET | /api/v1/dossiers/{applicationId} | Get dossier details, documents, and completeness status |
| POST | /api/v1/dossiers/{applicationId}/confirm | Confirm dossier completeness and set status to READY_FOR_CREDIT_REVIEW |
| POST | /api/v1/dossiers/{applicationId}/request-supplement | Request missing documents, set status to INCOMPLETE, and log reason |
| GET | /api/v1/dossiers/{applicationId}/supplement-requests | Get supplement request history from AuditLogs |

Full API specifications are available in [docs/api-contract.md](docs/api-contract.md).

## 6. Running Tests

Run all tests:

    ./mvnw test

Run specific test classes:

    ./mvnw test "-Dtest=DossierSupplementServiceTests,DossierSupplementControllerTests"

## TASK 02Q local Confirm integration boundary

The November 26, 2026 real Camunda 8.5.0 integration run passed 1/1: Confirm HTTP 202, operation COMPLETED, READY, one audit, native task/process completion and duplicate-confirm protection. It uses the isolated test BPMN, H2 and synthetic identity/review facts. See the live-test runbook below for command, engine keys and cold-index startup failure evidence; this is not team-workflow or production acceptance.

Backend uses Java 17, Spring Boot 4.1.2 and the PO-selected io.camunda.spring:spring-boot-starter-camunda:8.5.0. Confirm uses Zeebe 8.5 commands and Tasklist/Operate 8.5 query APIs. Use the isolated docs/testing/confirm-camunda85.compose.yaml and [live-test runbook](docs/testing/confirm-camunda-it.md); the root docker-compose.yml remains the team's legacy 8.2 stack and is not suitable for this Confirm runtime. Do not reuse older engine volumes. Earlier 8.10.9/8.10.10 test results are historical, not evidence for the current 8.5 implementation.

The candidate docs/db/confirm-02q-sqlserver-additive.sql passed migration plus Hibernate validate on an isolated synthetic SQL Server baseline in R9/R10; SQL Server persistence and Vietnamese Unicode tests passed 6/6 in R10. The approved team baseline has not been supplied or migration-tested, and no production schema upgrade was executed. Review the actual baseline before applying this script to an isolated copy. Hibernate defaults to JPA_DDL_AUTO=validate, so the app fails startup if required tables are missing. H2 tests use create-drop and do not validate SQL Server DDL. The full Maven regression on November 26, 2026 passed 139/139 tests after the 8.5 port. The prior November 21 result was 131/131. The earlier 137/137 count included nine stale Camunda 8.5 test results from a previous run. Runtime SQL Server startup now requires DB_PASSWORD from the environment; no password fallback is stored in application.properties.

The PO-authorized HTTP policy permits all /api/v1/** requests in every profile. Confirm services still require a trusted actor, reviewer role and case scope; Confirm POST still requires CSRF. permitAll() does not establish identity or authorize confirmation. Dev-only dossier CORS permits http://localhost:5173 and http://localhost:3000, including Authorization, Content-Type and X-XSRF-TOKEN request headers. No production IdP/case-scope provider or authoritative review-facts source is installed by default; missing dependencies fail closed.

Production process/task defaults now match Linh's workflow/retail_loan_process.bpmn: retail-loan-document-completeness / Activity_0462f5z. In the inspected develop revision cf008abc, both team BPMNs are present with the same process ID; deploy the selected resource explicitly. The detailed alternative has finalize-completeness-handoff and a different User Task. Matching IDs alone does not verify the team's OCR/DMN flow, READY branch or single-writer semantics. Frontend still needs expectedVersion, trusted authentication/CSRF and 200/202/status polling. See [API contract](docs/api-contract.md).

Team workflow deployment blocker verified November 26: the unchanged Linh BPMN from develop cf008abc is rejected by the real 8.5 engine with INVALID_ARGUMENT at Flow_0gcvgk9. Its condition starts with == rather than one FEEL-expression prefix =. The team resource remains unchanged; its owner must review the correction and validate the full workflow. See the [deployment evidence](docs/testing/confirm-camunda-it.md#separate-team-bpmn-deployment-check). The final ordinary Maven regression after the live run passed 139/139 (0 failures/errors/skips).

PR delivery validation on November 26: a fresh source export containing only the selected commit files passed 138/138 tests with ./mvnw.cmd -o -Daether.syncContext.named.factory=noop test. The workspace's 139-test result above also includes one local manual-demo HTTP test that is not part of this commit. This export had no previous build output or untracked demo fixtures; it validates the feature changes independently of those local files. It does not establish successful integration with the latest develop.

## Hướng dẫn cài đặt AI Service (Windows)
1. Cài đặt Tesseract OCR: Tải tại https://github.com/UB-Mannheim/tesseract/wiki (Nhớ tick chọn Vietnamese).
2. Cài đặt thư viện: `pip install -r ai/requirements.txt`
3. Khởi chạy Server: `python -m uvicorn ai.app:app --reload`
4. Truy cập Swagger UI: `http://127.0.0.1:8000/docs`

## Clean Deploy (`release/v1.0` — Full Docker Compose)

> **Lưu ý:** Dùng `docker-compose.release-v1.yml` cho bản phát hành `release/v1.0` (đã tích hợp đủ SQL Server 2022, Camunda 8.5, AI/OCR, ClamAV loopback `3310`, Backend và Frontend). Không dùng `docker-compose.yml` gốc (stack Camunda 8.2 cũ). Xem chi tiết vận hành và dự phòng sự cố tại [docs/handover/RUNBOOK_FINAL.md](docs/handover/RUNBOOK_FINAL.md).

### 1. Clone mã nguồn đúng nhánh hoặc tag phát hành
- Theo nhánh phát hành `release/v1.0`:
  ```powershell
  git clone -b release/v1.0 https://github.com/Thanh-Phong-05/Retail_Loan_Document_Completeness_Checker.git
  cd Retail_Loan_Document_Completeness_Checker
  ```
- Hoặc khóa cứng theo Tag nghiệm thu `<TAG_RELEASE_V1>` (ví dụ `v1.0.0`):
  ```powershell
  git clone https://github.com/Thanh-Phong-05/Retail_Loan_Document_Completeness_Checker.git
  cd Retail_Loan_Document_Completeness_Checker
  git checkout tags/<TAG_RELEASE_V1>
  ```

### 2. Tạo file biến môi trường local (không commit secret)
- **PowerShell:** `Copy-Item .env.release-v1.example .env.release-v1`
- **Bash:** `cp .env.release-v1.example .env.release-v1`
- Mở `.env.release-v1` và đặt `DB_PASSWORD` mạnh cục bộ. Giữ `JPA_DDL_AUTO=update` khi khởi tạo volume sạch lần đầu, sau khi chạy migration và seed chuẩn thì khóa về `JPA_DDL_AUTO=validate`.

### 3. Khởi tạo SQL Server, chạy migration `V1`–`V6` và bật toàn bộ dịch vụ
Thực hiện khối lệnh PowerShell hoặc Bash tại Mục 2 của [docs/handover/RUNBOOK_FINAL.md](docs/handover/RUNBOOK_FINAL.md) (mọi lệnh `docker compose` luôn kèm `--env-file .env.release-v1 -f docker-compose.release-v1.yml`).

### 4. Smoke Test sau khi toàn bộ container báo `healthy`
- **Frontend Portal:** `http://localhost:5173` *(đăng nhập bằng tài khoản lab/demo nội bộ cho vai trò Officer / Reviewer theo tài liệu vận hành nội bộ; không dùng mật khẩu thật trong môi trường sản xuất)*.
- **Backend API:** `http://localhost:8080/api/v1/dossiers`
- **AI/OCR Swagger:** `http://localhost:8000/docs`
- **Camunda 8.5:** Operate `http://localhost:8081` | Tasklist `http://localhost:8082`
- **Kiểm thử hồi quy nhanh:** `.\mvnw.cmd test "-Dtest=DossierStaleFlowTests,DossierStaleControllerTests,WorkflowBranchesAndVersioningTests"`
