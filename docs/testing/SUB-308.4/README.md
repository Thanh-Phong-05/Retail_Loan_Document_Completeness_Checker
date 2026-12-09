# SUB-308.4 – UI Regression Test

## 1. Thông tin kiểm thử

- Jira: UNIT02-122 / SUB-308.4
- Branch: `feature/SUB-308.4-ui-regression-test`
- Commit kiểm thử: `374293d`
- Thời gian kiểm thử: 06–09/12/2026
- Phương pháp: Manual UI Regression Test trên môi trường local (React, Spring Boot, SQL Server).

## 2. Kết quả kiểm thử

| Nhóm kiểm thử | Tổng | PASS |
|---|---:|---:|
| UI-01 – Upload | 6 | 6 |
| UI-02 – Danh sách hồ sơ | 4 | 4 |
| UI-03 – Review Workspace | 4 | 4 |
| UI-04 – Checklist lỗi | 6 | 6 |
| UI-05 – PDF Viewer | 7 | 7 |
| UI-06 – Thông báo lỗi tiếng Việt | 4 | 4 |
| UI-07 – Tràn chữ và bố cục | 3 | 3 |
| UI-08 – Trạng thái Loading | 3 | 3 |
| UI-09 – Reload trang | 3 | 3 |
| **Tổng cộng** | **40** | **40** |

Theo kết quả kiểm thử đã ghi nhận: 40 PASS, 0 FAIL, 0 BLOCKED, 0 NOT RUN. Tỷ lệ PASS: 100% trong phạm vi kiểm thử đã thực hiện.

## 3. Các lỗi đã phát hiện và khắc phục

| Bug ID | Nội dung | Biện pháp xử lý | Retest |
|---|---|---|---|
| BUG-001 | Tên người vay tiếng Việt bị mất dấu | Chuyển cột `applicant_name` sang NVARCHAR và bổ sung `@Nationalized` trong entity Application; cung cấp script SQL chuyển đổi | PASS |
| BUG-002 | Thông báo lỗi tài liệu không hợp lệ bằng tiếng Anh | Việt hóa thông báo trong FileStorageService và cập nhật FileStorageServiceTests | PASS |

FileStorageServiceTests: 3 tests, 0 failures, 0 errors. Commit sửa BUG-002: `374293d`.

## 4. Phạm vi và giới hạn

- Các case UI-04-02, UI-04-03, UI-04-04, UI-04-05 sử dụng dữ liệu giả lập có kiểm soát trong SQL Server.
- UI-04-05 đã kiểm thử pageAnchor = 0 và 99; chưa kiểm thử trực tiếp giá trị NULL do DTO sử dụng kiểu int.
- UI-05-06 sử dụng PDF kiểm thử bị làm hỏng tạm thời để xác minh khả năng xử lý lỗi của Viewer.
- Dữ liệu SQL và PDF gốc đã được khôi phục theo kết quả xác nhận của người kiểm thử.
- UI-09-02 kiểm thử dữ liệu chưa lưu nháp; chưa kiểm thử riêng việc khôi phục bản nháp đã lưu.
- Chưa xác nhận tích hợp AI/OCR End-to-End. Kết quả UI không thay thế kết quả kiểm thử tích hợp.
- Kết quả chạy toàn bộ Maven Test và Frontend Build cần đối chiếu với log thực tế khi bàn giao.
- Bản ghi tên người vay đã mất dấu trước khi sửa Unicode không tự động được khôi phục bằng việc đổi kiểu cột.

## 5. Tài liệu bàn giao

- `SUB-308.4_UI_Regression_Test.xlsx`: Summary, Test Cases, Bug List, Evidence và Retest.
- `evidence/`: ảnh chụp màn hình và kết quả API tương ứng với các Evidence ID trong Excel.

Chỉ đưa dữ liệu kiểm thử đã loại bỏ thông tin cá nhân nhạy cảm vào repository.
