# Runbook Khởi chạy & Kịch bản Test / Demo Theo RFP

Tài liệu này hướng dẫn khởi động toàn bộ hệ thống (SQL Server + Camunda 8.5 + AI OCR + Backend + Frontend) và kịch bản test 10 bước bám sát trực tiếp **Mục 13 (Evaluation Method)** của RFP UNIT.

---

## Phần 1 — Runbook Khởi chạy hệ thống (Windows)

### Bước 1: Bật SQL Server (`MSSQLSERVER`)
Mở PowerShell với quyền **Administrator**:
```powershell
Start-Service MSSQLSERVER
```

### Bước 2: Bật cụm Camunda 8.5 trên Docker Desktop
```powershell
docker compose -f docs/testing/confirm-camunda85.compose.yaml up -d
```
- **Camunda Operate:** `http://127.0.0.1:18091` (`demo` / `demo`)
- **Camunda Tasklist:** `http://127.0.0.1:18092` (`demo` / `demo`)

### Bước 3: Bật AI OCR FastAPI (cổng `8000`)
```powershell
python -m uvicorn ai.app:app --host 127.0.0.1 --port 8000
```

### Bước 4: Bật Backend Spring Boot nối Camunda 8.5 + SQL Server (cổng `8080`)
```powershell
$env:CAMUNDA_ENABLED = 'true'
$env:CAMUNDA_DEPLOY_WORKFLOW = 'true'
$env:CAMUNDA_GRPC_ADDRESS = 'http://127.0.0.1:27500'
$env:CAMUNDA_REST_ADDRESS = 'http://127.0.0.1:18088'
$env:CAMUNDA_OPERATE_ADDRESS = 'http://127.0.0.1:18091'
$env:CAMUNDA_TASKLIST_ADDRESS = 'http://127.0.0.1:18092'
$env:APP_AI_BASE_URL = 'http://127.0.0.1:8000'
.\mvnw.cmd spring-boot:run
```

### Bước 5: Bật Frontend React (cổng `5173`)
```powershell
cd frontend
npm run dev
```
Truy cập ứng dụng tại **`http://localhost:5173`**.

### Tài khoản mặc định (lưu bền vững trong SQL Server `app_users`)
| Vai trò | Cổng đăng nhập | Tài khoản | Mật khẩu |
|---|---|---|---|
| **Khách hàng mẫu** | `http://localhost:5173/login` | `079099001234` | `customer123` |
| **Cán bộ tiếp nhận (Officer)** | `http://localhost:5173/admin/login` | `officer` | `officer123` |
| **Cán bộ thẩm định (Reviewer)** | `http://localhost:5173/admin/login` | `reviewer` | `reviewer123` |

---

## Phần 2 — Kịch bản Test & Demo 10 bước (Bám sát RFP Mục 13)

### Kịch bản 1: Đăng ký khách hàng mới & lưu bền vững DB (`SEC 01`)
1. Mở `http://localhost:5173/login` → bấm **Đăng ký ngay**.
2. Nhập CCCD 12 số mới (VD: `079099112233`), Họ tên tiếng Việt có dấu (VD: `Trần Minh Tuấn`), SĐT, mật khẩu `123456` → bấm **Tạo tài khoản**.
3. **Kỳ vọng:** Báo thành công, tự chuyển về `/login` và điền sẵn CCCD; đăng nhập thành công; F5 reload trang hoặc bấm logo xanh `meridian` vẫn giữ nguyên phiên đăng nhập.

### Kịch bản 2: Chặn đăng nhập chéo cổng & Truy cập chéo hồ sơ (`DOC 01`, `SEC 01`)
1. Thử lấy tài khoản `officer` đăng nhập vào cổng Khách hàng (`/login`) → **Kỳ vọng:** Bị từ chối ngay.
2. Thử lấy tài khoản khách hàng mới (`079099112233`) gọi xem file/export của hồ sơ thuộc `079099001234` → **Kỳ vọng:** Server trả `403 Forbidden`.

### Kịch bản 3: Nộp bộ hồ sơ lỗi — Thiếu mặt sau CCCD / Thiếu kỳ sao kê / Ảnh mờ (`INT 01–03`, `DOC 05`)
1. Đăng nhập khách hàng `079099001234` → **Đăng ký vay mới** → chọn gói vay → sang trang Tải chứng từ.
2. Kéo thả 4 tệp từ `docs/test-dataset/Dataset_Bo3_Thieu_Sao_Ke/` (hoặc `Dataset_Bo2_Thieu_CCCD_Mat_Sau/`, `Dataset_Bo4_File_Mo/`).
3. **Kỳ vọng:** Cột phải nhận diện ngay **4/4 nhóm** → bấm **Gửi hồ sơ**.
4. Đăng nhập `reviewer` tại `/admin/login` → mở hồ sơ vừa nộp:
   - Sau ~8–12 giây (tự động làm mới mỗi 3s), AI OCR trả kết quả tiếng Việt có dấu sắc nét (không lỗi `?`).
   - File lỗi hiện badge đỏ/vàng kèm nút **Xem lỗi tại Trang X →** nhảy đúng tới trang PDF bị lỗi (`Page Anchor`).
   - Hồ sơ ở trạng thái **Thiếu hồ sơ**, nút **Xác nhận bàn giao** bị khóa; nút **Yêu cầu bổ sung ngay** sáng nổi bật.

### Kịch bản 4: Nộp bộ hồ sơ chuẩn — Luồng trọn vòng Camunda 8.5 (`CAM 01–05`, `REV 02`)
1. Khách hàng `079099001234` tạo hồ sơ mới, tải 4 tệp từ `docs/test-dataset/Dataset_Bo1_Chuan/` → bấm **Gửi hồ sơ**.
2. Mở **Camunda Operate** (`http://127.0.0.1:18091`) → thấy process instance `retail-loan-document-completeness` đi qua `AI OCR Check` → `Evaluate DMN` → dừng tại User Task `Staff Review` (không tự động duyệt bỏ qua con người).
3. Vào trang Review bằng `reviewer` → thấy **4/4 Hợp lệ**, trạng thái **Cần rà soát**, nút **Xác nhận & Chuyển xử lý** sáng xanh.
4. Bấm **Xác nhận & Chuyển xử lý** → nhập ghi chú → xác nhận → **Kỳ vọng:** Hoàn tất User Task trên Camunda 8.5, hồ sơ chuyển sang **`READY_FOR_CREDIT_REVIEW`** (Sẵn sàng thẩm định tín dụng).

### Kịch bản 5: Phân quyền `officer` vs `reviewer` (`CAM 05`, `REV 02`)
1. Đăng nhập `officer` / `officer123` tại `/admin/login` → mở 1 hồ sơ đủ điều kiện.
2. **Kỳ vọng:** `officer` xem được PDF, rà soát được tài liệu và gửi yêu cầu bổ sung, nhưng nút **Xác nhận bàn giao** bị khóa (chỉ `reviewer` mới có quyền Confirm).

### Kịch bản 6: Human-in-the-loop — Cán bộ sửa phân loại & chấp nhận chứng từ (`REV 01`, `REV 03`, `DAT 03`)
1. Đăng nhập `reviewer`, mở một hồ sơ đang có cảnh báo AI (VD: `APP-2026-CAM915`).
2. Trên thẻ chứng từ, bấm **Sửa** → đổi loại giấy tờ hoặc chọn **Chấp nhận (Đạt)** + nhập lý do → bấm **Lưu rà soát**.
3. **Kỳ vọng:** Thẻ hiện badge **Cán bộ đã duyệt** kèm ghi chú; kết quả gốc của AI vẫn được bảo toàn riêng trong DB & bản Export; ghi nhận sự kiện `DOCUMENT_REVIEWED` vào Audit Log.

### Kịch bản 7: Ngoại lệ chính sách Maker-Checker & Chặn miễn giảm CCCD (`REV 02`, `REV 05`)
1. Đăng nhập `officer` → mở hồ sơ → ở khối **Ngoại lệ chính sách (Maker-Checker)** bấm **+ Đề xuất**:
   - **Thử 1:** Chọn `CCCD (sẽ bị chặn theo luật)` + nhập lý do → gửi → **Kỳ vọng:** Backend chặn ngay `400 STATUTORY_OBLIGATION_NON_WAIVABLE`.
   - **Thử 2:** Chọn `Hợp đồng lao động`, hạn 14 ngày, nhập lý do → gửi → **Kỳ vọng:** Tạo ngoại lệ trạng thái `PENDING`.
   - **Thử 3:** `officer` bấm **Phê duyệt** chính ngoại lệ mình vừa tạo → **Kỳ vọng:** Bị chặn `403`.
2. Đăng xuất, đăng nhập `reviewer` (người khác!) → bấm **Phê duyệt** ngoại lệ đó → **Kỳ vọng:** Chuyển sang `APPROVED` và ghi `EXCEPTION_APPROVED` vào Audit Log. (Nếu chính `reviewer` tạo ngoại lệ rồi tự bấm Phê duyệt cũng bị chặn `403 SELF_APPROVAL_DENIED`!).

### Kịch bản 8: Stale Readiness khi nộp phiên bản mới `v2` (`REV 04`, `ARC 04`)
1. Trên hồ sơ đã `READY_FOR_CREDIT_REVIEW` (từ Kịch bản 4), khách hàng chủ hồ sơ nộp bổ sung tạo phiên bản `v2`.
2. Đăng nhập `reviewer` mở lại hồ sơ đó → **Kỳ vọng:** Xuất hiện banner vàng **`STALE — Cần rà soát lại`**, giữ nguyên bản ghi xác nhận `v1` trong lịch sử và có Audit Log `READINESS_INVALIDATED_STALE`.

### Kịch bản 9: Export gói bằng chứng JSON & In báo cáo PDF (`ARC 05`, `CAT 06`, `SEC 03`)
1. Trên trang Review, bấm **Xuất JSON** → tải về `Evidence_<APP-ID>_v<N>.json` (chứa `exportMetadata.disclaimer`, `scope`, `documents` kèm SHA-256, `confirmations`, `auditTrail` đã che số CCCD).
2. Bấm **In PDF** → mở bản báo cáo chuẩn có bảng đối chiếu AI/Cán bộ, Audit Trail và lưu ý pháp lý.

### Kịch bản 10: Controlled Manifest Import (`DOC 01`, `ARC 01`)
Gửi `POST /api/v1/dossiers/import-manifest` với `manifest.json` (`expectedFileCount: 4`) nhưng chỉ đính kèm 3 tệp → **Kỳ vọng:** Server từ chối ngay `400 INCOMPLETE_MANIFEST_BATCH`; gửi đủ 4 tệp → `201 Created` và ghi log `MANIFEST_IMPORTED`.
