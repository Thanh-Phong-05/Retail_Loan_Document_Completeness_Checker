# Kịch Bản Trình Diễn Trực Tiếp 11 Tình Huống (Live Demo Runbook — Phần 13 RFP)

* **Dự án:** Retail Loan Document Completeness Checker (BANK-AI-07)
* **Giai đoạn:** Sprint 4 — Hoàn thiện Nghiệp vụ & Nghiệm thu Kỹ thuật (15/12/2026 – 26/12/2026)
* **Phiên bản:** 1.0 (Nâng cấp từ `docs/RUNBOOK_AND_DEMO_SCENARIO.md`)
* **Ngày lập:** 20/12/2026
* **Người lập:** Nguyễn Thanh Phong (Product Owner)
* **Người kiểm duyệt:** ThS. Hàn Trung Định / Đại diện Công ty Cổ phần Công nghệ UNIT
* **Hạn hoàn thành PO:** 24/12/2026
* **Phạm vi đối chiếu:** Phần 13 RFP (Evaluation Method), `docs/System_Status_Codes.md` (v2.0), `docs/openapi-core-p0.yaml`

---

## Phần 1 — Chuẩn bị môi trường & dữ liệu trình diễn

### 1.1. Khởi động 5 dịch vụ trên máy Windows

1. **SQL Server (`MSSQLSERVER`)** — mở PowerShell (Administrator):

   ```powershell
   Start-Service MSSQLSERVER
   Get-Service MSSQLSERVER
   ```

   Kiểm tra cơ sở dữ liệu đã chạy đủ các script nâng cấp Sprint 4 trong `docs/db/` và `database/scripts/V1_Create_WorkerExecutionLogs.sql`.

2. **Camunda Zeebe & Operate 8.5 (Docker Desktop)** — tại thư mục gốc dự án:

   ```powershell
   docker compose up -d
   docker compose ps
   ```

   Xác nhận sơ đồ `workflow/retail_loan_process.bpmn` và bảng quyết định `workflow/retail_loan_completeness.dmn` đã triển khai thành công, không lỗi cú pháp.

3. **Python AI/OCR Service (FastAPI)** — mở cửa sổ PowerShell mới tại thư mục gốc:

   ```powershell
   .\.venv\Scripts\Activate.ps1
   cd ai\classifier
   uvicorn app:app --reload
   ```

   Lưu ý: dịch vụ FastAPI chính nằm ở `ai/classifier/app.py` (không dùng nhầm wrapper `ai/app.py`).

4. **Spring Boot Backend (kèm Camunda Worker)** — mở cửa sổ PowerShell mới tại thư mục gốc:

   ```powershell
   .\mvnw.cmd spring-boot:run
   ```

   Đảm bảo `src/main/resources/application.properties` trỏ đúng vào SQL Server, Camunda Zeebe và URL của Python AI/OCR Service.

5. **React Frontend (Vite)** — mở cửa sổ PowerShell mới:

   ```powershell
   cd frontend
   npm run dev
   ```

   Đối chiếu biến môi trường kết nối Backend trong `frontend/.env.example`.

### 1.2. Tài khoản & dữ liệu trình diễn cần nạp sẵn

* **Nhóm tài khoản Demo:** Chuẩn bị tối thiểu 3 tài khoản theo `docs/testing/UNIT02-87-po-handoff.md` và `docs/db/p2-exceptions-and-users.sql`:
  * Tài khoản `Loan Officer` (Maker) thuộc **Tổ chức A**: tải hồ sơ, xác minh 3 lớp, đề xuất ngoại lệ và thử tự duyệt.
  * Tài khoản `Approver / Trưởng nhóm` (Checker) thuộc **Tổ chức A** (khác tài khoản Maker): duyệt ngoại lệ 2 cấp.
  * Tài khoản nhân viên thuộc **Tổ chức B** (khác `lender_id`): kiểm chứng chặn truy cập chéo tổ chức.
* **Thư mục 11 bộ hồ sơ mẫu:** Đặt tại `samples/demo_11_cases/DEMO-01` đến `samples/demo_11_cases/DEMO-11`.
* **Kiểm tra trước giờ báo cáo (30 phút trước phiên demo):** Làm mới dữ liệu sạch xung đột, mở sẵn tab giao diện web, tab Camunda Operate, tab Postman (nạp `docs/testing/UNIT02-87-po.postman_collection.json`) và 3 tài liệu trong `docs/handover/`.

---

## Phần 2 — Kịch bản trình diễn trực tiếp 11 tình huống bắt buộc (Phần 13 RFP)

| Mã Demo | Tình huống Phần 13 RFP | Bộ dữ liệu mẫu | Các bước thao tác trực tiếp | Kết quả kỳ vọng (Tiêu chí Pass) | Bằng chứng ghi nhận / Đối chiếu |
| --- | --- | --- | --- | --- | --- |
| DEMO-01 | Thiếu ngữ cảnh trả về `UNKNOWN` | `samples/demo_11_cases/DEMO-01/` (gửi tệp thiếu thông tin sản phẩm/ngữ cảnh hồ sơ) | Tải hồ sơ không truyền đủ ngữ cảnh gói vay/loại chứng từ qua `/admin/upload` (hoặc Postman API) và chạy đánh giá DMN | Hệ thống không tự suy đoán `READY` hay `MISSING` cứng; trả kết quả `UNKNOWN` kèm giải thích thiếu ngữ cảnh trong `System_Status_Codes.md` | Ảnh UI trạng thái `UNKNOWN`, phản hồi JSON API, kết quả `workflow/retail_loan_completeness.dmn` |
| DEMO-02 | Chứng từ thay thế hợp lệ | `samples/demo_11_cases/DEMO-02/` (dựa trên `Dataset_Bo1_Chuan`, thay 1 chứng từ bằng chứng từ thay thế được chấp nhận) | Tải bộ hồ sơ có chứng từ thay thế, mở `ReviewWorkspacePage`, đối chiếu bảng 3 lớp và xác nhận chấp nhận thủ công | AI gắn gợi ý khớp nhóm chứng từ thay thế; cán bộ xác nhận hợp lệ, hệ thống chấp nhận mục bắt buộc và không khóa oan nút Xác nhận bàn giao | Ảnh màn hình `ReviewWorkspacePage`, bản ghi `ExtractedFieldVerification` |
| DEMO-03 | Sao kê trùng trang | `samples/demo_11_cases/DEMO-03/` (sao kê 3 trang nhưng Trang 3 chụp trùng Trang 1) | Nạp tệp sao kê trùng trang lên hồ sơ; xem phản hồi JSON AI và bảng kiểm kê trên `ReviewWorkspacePage` | Dịch vụ AI phát hiện Trang 3 trùng mã băm với Trang 1, gắn cờ trùng lặp, chỉ đếm đủ 2 tháng thực tế và cảnh báo thiếu kỳ sao kê | JSON phản hồi AI có cờ trang trùng, ảnh cảnh báo thiếu kỳ sao kê |
| DEMO-04 | Thiếu kỳ lương | `samples/demo_11_cases/DEMO-04/` (dùng `3_SaoKeLuong_ThieuThang8_NguyenVanA.pdf` từ `Dataset_Bo3_Thieu_Sao_Ke`) | Tải đủ CCCD, HĐLĐ, Đơn vay nhưng sao kê thiếu tháng 8; kiểm tra kết quả DMN và trạng thái nút Xác nhận bàn giao | Hệ thống phát hiện thiếu 1 kỳ lương (đủ 2/3 tháng theo `ASM-02`), chặn xác nhận bàn giao chuẩn và cho phép tạo yêu cầu bổ sung hoặc đề xuất ngoại lệ | Ảnh UI thiếu kỳ lương, trạng thái `ConfirmHandoffModal` bị khóa |
| DEMO-05 | CCCD mờ | `samples/demo_11_cases/DEMO-05/` (dùng `1_CCCD_Mo_NguyenVanA.pdf` và `1_CCCD_MatTruoc_Mo.jpg` từ `Dataset_Bo4_File_Mo`) | Tải bộ hồ sơ chứa CCCD mờ; mở `ReviewWorkspacePage` và bấm vào dòng số CCCD | AI không tự đoán bừa ký tự mờ (trả `null` hoặc cờ độ tin cậy thấp); bấm dòng dữ liệu tự nhảy tới đúng trang (`pageAnchor`); cán bộ sửa vào `verified_value` vẫn giữ nguyên `raw_value` và số `0` đầu chuỗi | Ảnh `ThreeLayerVerificationTable.jsx` hiển thị song song `raw_value`, `normalized_value`, `verified_value` |
| DEMO-06 | PDF hỗn hợp | `samples/demo_11_cases/DEMO-06/` (1 tệp PDF gộp chung CCCD và Hợp đồng lao động) | Tải tệp PDF hỗn hợp; kiểm tra kết quả phân đoạn trả về từ AI và giao diện xem PDF | API phân đoạn chính xác thành 2 nhóm chứng từ riêng kèm đúng khoảng số trang gốc (`pageAnchor`); người dùng nhảy được tới đúng trang từng loại giấy tờ | JSON kết quả phân đoạn, ảnh khung xem PDF bên phải |
| DEMO-07 | Thay thế trang bổ sung | `samples/demo_11_cases/DEMO-07/` (chốt sẵn hồ sơ từ `Dataset_Bo1_Chuan`, sau đó nạp bản Hợp đồng lao động thay thế) | Hoàn tất duyệt một hồ sơ ở trạng thái sẵn sàng bàn giao; sau đó tải đè/bổ sung bản HĐLĐ mới | Hồ sơ lập tức chuyển trạng thái `STALE`, hiện banner cảnh báo nguyên nhân và thời điểm, khóa nút xuất bàn giao cũ, giữ nguyên lịch sử quyết định trước đó (`DossierDecisionHistory`) và mở lại tác vụ rà soát | Ảnh banner `STALE`, bản ghi lịch sử bất biến trong SQL Server |
| DEMO-08 | Tự duyệt ngoại lệ bị chặn (Maker–Checker) | `samples/demo_11_cases/DEMO-08/` (hồ sơ thiếu chứng từ từ `Dataset_Bo3_Thieu_Sao_Ke`) | Đăng nhập tài khoản `Loan Officer` (Tổ chức A), gửi đề xuất ngoại lệ thiếu sao kê; thử bấm duyệt ngay trên UI và gọi thẳng API duyệt bằng chính tài khoản đó; sau đó chuyển sang tài khoản `Approver` (Tổ chức A) để duyệt | Giao diện vô hiệu hóa nút Phê duyệt với chính người tạo; gọi API trực tiếp bị Backend chặn cứng với mã **`403 Forbidden`** (ProblemDetail RFC 7807). Khi đổi sang tài khoản `Approver` khác người tạo thì duyệt thành công | Ảnh nút duyệt bị khóa, ảnh Postman `403 Forbidden`, ảnh duyệt thành công ở tài khoản Trưởng nhóm |
| DEMO-09 | Đổi quy định gây `STALE` | `samples/demo_11_cases/DEMO-09/` (hồ sơ đã chốt đạt chuẩn theo quy định v1, ví dụ kỳ sao kê 3 tháng) | Chốt hồ sơ với cấu hình quy định hiện hành; kích hoạt thay đổi phiên bản quy định (`DossierStaleController` / cập nhật tham số 3 tháng sang 6 tháng) | Hệ thống đánh dấu toàn bộ hồ sơ bị ảnh hưởng sang `STALE` kèm mã nguyên nhân đổi phiên bản quy định, khóa bàn giao cũ và yêu cầu xác nhận lại; không sửa/xóa bản ghi cũ | Ảnh trạng thái `STALE` kèm mã lý do, đối chiếu `StaleReasonCode.java` và `DossierDecisionHistory` |
| DEMO-10 | Đổi gói nhập liệu | `samples/demo_11_cases/DEMO-10/` (cùng 1 bộ `Dataset_Bo1_Chuan` chạy qua luồng upload trực tiếp `/admin/upload` và luồng nhập Manifest qua `ManifestImportController.java`) | Nạp hồ sơ bằng gói tải tệp trực tiếp; sau đó tạo hồ sơ thứ 2 qua API nhập Manifest (có dữ liệu metadata/hash nguồn) và mở cùng không gian thẩm định | Cả 2 kênh nhập liệu đều hội tụ về cùng mô hình `DossierSnapshot`, `DocumentFile` và `ReviewWorkspacePage`, giữ nguyên yêu cầu chứng thực Snapshot và kiểm kê mẫu số đầy đủ | Ảnh hai hồ sơ trên Dashboard/Workspace, log Postman Manifest import |
| DEMO-11 | Truy cập chéo tổ chức bị chặn (`lender_id`) | `samples/demo_11_cases/DEMO-11/` (dùng mã hồ sơ vừa tạo ở Tổ chức A) | Giữ mã hồ sơ của Tổ chức A; đăng nhập/đổi header xác thực sang tài khoản nhân viên thuộc Tổ chức B, gọi API xem chi tiết hồ sơ, tải file PDF gốc và xuất gói `.zip` | Toàn bộ yêu cầu đọc, xem tệp, chỉnh sửa hoặc xuất gói bằng chứng chéo `lender_id` đều bị Backend chặn cứng với mã **`403 Forbidden`** và ghi nhật ký bảo mật | Kết quả Postman `403 Forbidden`, tham chiếu `LenderContextResolver.java` và `DossierFileOwnershipTests.java` |

### Tình huống dự phòng nhanh khi Q&A với UNIT

* **Kiểm chứng từ chối tự động hợp thức hóa AI:** Mở ngay hồ sơ vừa chạy OCR xong dù mọi file `VALID` và bấm/gọi API Confirm → hệ thống chặn ngay vì chưa xác minh trường dữ liệu và chưa chứng thực Snapshot.
* **Kiểm chứng gói bằng chứng ngoại tuyến `.zip`:** Sau khi chốt một hồ sơ ở `DEMO-02` hoặc `DEMO-10`, tải gói `.zip` qua `GET /api/v1/dossiers/{id}/export-package`, giải nén ngoại tuyến và mở `evidence_manifest.json`, `checklist_summary.csv` (thoát ký tự `=`, `+`, `-`, `@`), `readiness_report.pdf`/`.docx` để chứng minh hiển thị tiếng Việt, mã băm SHA-256 và dòng miễn trừ trách nhiệm.
* **Kiểm chứng tệp đặt mật khẩu không sập AI:** Nạp 1 tệp PDF đặt mật khẩu vào `/admin/upload` → kiểm tra API AI trả trạng thái `ENCRYPTED` an toàn (không lỗi 500) và giao diện liệt kê rõ trong mẫu số đầy đủ.

---

## Phần 3 — Phương án dự phòng sự cố trong buổi trình diễn

* **AI/OCR chậm hoặc tạm ngừng:** Bật chế độ dự phòng thủ công (`Manual Fallback`) trên `ReviewWorkspacePage` để cán bộ tự nhập và lưu `verified_value`, đồng thời chỉ ra quy tắc bảo mật không tự động cho qua.
* **Camunda Worker mất kết nối mạng:** Đối chiếu `WorkerExecutionLog` trên SQL Server và ảnh chụp màn hình Camunda Operate có sẵn trong báo cáo kiểm thử `CAT-01`, `CAT-02`, `CAT-04`.
* **Xung đột phiên bản dữ liệu (`409 Conflict`):** Giải thích trực tiếp đây là cơ chế khóa đồng thời lạc quan (`expectedVersion`) giúp ngăn 2 cán bộ ghi đè nhầm lên nhau; tải lại trang để đồng bộ phiên bản mới nhất.

---

## Phần 4 — Biên bản diễn tập trước báo cáo

* **Ngày diễn tập toàn trình dự kiến:** 23/12/2026 (sau hạn thu thập bằng chứng từ 9 thành viên).
* **Điều kiện thông qua:** Chạy liền mạch **11/11 tình huống** từ `DEMO-01` đến `DEMO-11` không phát sinh lỗi nghiêm trọng, đối chiếu khớp số lượng với Ma trận 98 mã RFP.