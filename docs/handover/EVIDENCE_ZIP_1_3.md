# Gói bằng chứng 1.3 · ARC-05

## Xuất và kiểm tra

Cán bộ OFFICER hoặc REVIEWER được cấp quyền dùng `GET /api/v1/dossiers/{applicationId}/export.zip?dossierVersion=1`. Luôn truyền phiên bản cụ thể khi tái kiểm tra. Nếu bỏ qua, API chọn phiên bản mới nhất. Không đưa thông tin xác thực vào đường dẫn.

| Tệp | Nội dung |
|---|---|
| manifest.json | Mã xuất, hồ sơ, phiên bản, thông tin lưu giữ và SHA-256 của ba tệp còn lại. Tính mã băm trên byte gốc trước khi lưu lại bằng phần mềm văn phòng. |
| evidence.json | Kết quả máy và quyết định cán bộ, trang đối chiếu, tham chiếu nhật ký, chính sách khi tiếp nhận, mã yêu cầu, ngoại lệ, thời gian xuất và thông tin niêm phong nếu có. |
| evidence.csv | Một dòng mỗi tệp theo định dạng tương thích cũ. Dòng có giá trị dễ bị hiểu là công thức được bảo vệ ở cấp ô. Dùng JSON để xem chi tiết từng trang. |
| report.docx | Biên bản tiếng Việt và tuyên bố giới hạn sử dụng. Mở ngoại tuyến được. |

Mã băm nội bộ hỗ trợ đối chiếu toàn vẹn. Đối chiếu thêm mã băm ZIP với sổ giao nhận độc lập nếu cần xác thực nguồn gói. Báo cáo chỉ cung cấp thông tin về tính đầy đủ, không cho phép cấp tín dụng hoặc giải ngân.

## Cấu hình trước khi tiếp nhận

Chạy migration V6 sau V5 trên cơ sở dữ liệu đã có bảng. V6 thêm ba cột cho phép NULL. Không gán lại chính sách, trang hay quyết định cho hồ sơ lịch sử.

Chạy tiếp [V7](../../database/scripts/V7_ManifestPolicyVersion.sql) trước khi bật `validate`. Cột `manifest_policy_version_hash` lưu SHA-256 của riêng `policyVersion` do manifest khai báo sau khi bỏ khoảng trắng hai đầu. Các phiên bản cũ và lô tải trực tiếp giữ NULL. Bản niêm phong mới có thêm giá trị này khi có khai báo. Chính sách xuất và mã yêu cầu vẫn lấy từ cấu hình của bên cho vay.

Khi nhập lại sau bàn giao, nếu hai khai báo khác nhau, hệ thống ghi `POLICY_VERSION_CHANGED` và yêu cầu rà soát toàn bộ, kể cả khi tệp cũng thay đổi. Khi thiếu khai báo cũ, không suy diễn chính sách từ nhật ký. Với cùng tập nội dung và ngữ cảnh, lần nhập lại tạo phiên bản manifest mới và ghi `MANIFEST_CHANGED`.

Backend đọc `app.evidence-export.policy-binding` qua cấu hình Spring. Với Docker Compose, đặt `APP_EVIDENCE_EXPORT_POLICY_BINDING` trong môi trường backend. Chỉ dùng mã đã được đơn vị cho vay xác nhận. Cấu hình hiện hỗ trợ một cặp ngân hàng và sản phẩm, mỗi nhóm tài liệu có một mã yêu cầu riêng. Chuỗi sau chỉ dùng ở môi trường thử tách biệt.

```text
LENDER_DEFAULT;UNSECURED_SALARIED_LOAN;LAB-ONLY-01;NATIONAL_ID=LAB-ID;LABOR_CONTRACT=LAB-CONTRACT;BANK_STATEMENT=LAB-STATEMENT;LOAN_APPLICATION=LAB-APPLICATION
```

Mỗi mã có 1–50 ký tự, bắt đầu bằng chữ hoặc số ASCII, tiếp theo có thể dùng thêm dấu chấm, gạch ngang và gạch dưới. Thiếu nhóm, trùng mã hoặc sai định dạng làm cấu hình không hợp lệ. Để trống nếu chưa có mapping. Với hồ sơ thiếu cấu hình hoặc khác phạm vi, báo cáo ghi chưa có thông tin, JSON giữ NULL. Không dùng mã giả thay cho mã chính thức.

Hệ thống lưu cấu hình khi tạo phiên bản hồ sơ và đưa mã băm của cấu hình vào dữ liệu niêm phong. Đối chiếu đúng phiên bản, ngân hàng và sản phẩm khi xuất. Sau khi thay đổi chính sách, cần kiểm tra chính sách áp dụng ở lần tái thẩm định. Không dùng phiên bản khi tiếp nhận để khẳng định chính sách mới đã được áp dụng.

## Truy vết

- `documents[].pages[]` kiểm kê trang từ 1. Kết quả chưa có, chưa phân loại hoặc ảnh mờ vẫn hiện để rà soát. `pages[].requirementId` theo loại máy nhận diện. Mã cấp tệp ưu tiên loại cán bộ đã chỉnh. Trang chưa phân loại không tự nhận mã của trang bên cạnh.
- `machinePageAnchor` giữ trang máy đề xuất. Cán bộ chọn `reviewerPageAnchor` trong màn hình rà soát. API PATCH `/api/v1/dossiers/{applicationId}/files/{fileId}/review` nhận trang nguyên dương trong phạm vi tệp cùng quyết định ACCEPTED hoặc REJECTED. Khách tích hợp cũ có thể bỏ qua trường này. Khi đó trang nguồn có thể là trang máy đề xuất.
- `sourcePageLink` là đường dẫn tương đối theo mã tệp. Mở bằng máy chủ của môi trường gốc với tài khoản có quyền. Phần `#page=N` dành cho trình xem PDF. Nếu trình xem bỏ qua fragment, vào trang N. Đối chiếu SHA-256 của byte trả về với `sha256` của tài liệu. Liên kết không chứa token, đường dẫn ổ đĩa hay nội dung OCR.
- `reviewerDecision`, `reviewedAt` và `reviewAuditId` cho phép đối chiếu quyết định với bản ghi DOCUMENT_REVIEWED trong hệ thống. Gói không công khai tên đăng nhập hoặc ghi chú tự do. Thiếu quyết định vẫn hiện là chưa ghi nhận.
- Khi có niêm phong, kiểm tra lại trước khi xuất. Nếu dữ liệu đã lệch, xử lý lỗi `EVIDENCE_SNAPSHOT_MISMATCH` bằng quy trình rà soát và niêm phong lại. Không chỉnh trực tiếp gói ZIP.
