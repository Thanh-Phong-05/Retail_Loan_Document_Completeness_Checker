# DEMO-07 — Hai cán bộ sửa cùng một trường

1. Dùng bản sao `DEMO-01_Chuan` với mã `DEMO-07` và phiên bản hồ sơ 1. Mở hai tab có quyền xác minh. Cả hai cùng đọc `GET /api/v1/dossiers/DEMO-07/fields?version=1`.
2. Chọn cùng một trường chưa xác minh có `fieldRevision = 0`. Mẫu `expected_conflict_payload.json` dùng trường thử `tab_probe`. Khi dùng giao diện, thay bằng khóa trường thực tế và dùng số phiên bản đã đọc.
3. Gửi phần `body` của phiên A đến `PATCH /api/v1/dossiers/DEMO-07/fields/verify`. Mong đợi HTTP 200, trường lên phiên bản 1 và `dossierVersion` vẫn là 1.
4. Phiên B gửi giá trị khác với `expectedFieldRevision = 0`. Mong đợi HTTP 409 `VERSION_CONFLICT`, giao diện báo xung đột và giữ nguyên dữ liệu đã lưu. Nếu hai yêu cầu đến đồng thời, chỉ một yêu cầu được lưu.
5. Tải lại, đối chiếu giá trị mới và chỉ thử lại sau khi xác nhận thay đổi. Dùng `expectedFieldRevision = 1` để nhận HTTP 200 và `fieldRevision = 2`.

Nộp bộ chứng từ mới sẽ tạo phiên bản hồ sơ mới. Khi đó, yêu cầu sửa phiên bản hồ sơ cũ phải bị chặn riêng.
