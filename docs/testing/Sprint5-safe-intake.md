# Sprint 5 • Quét tệp trước OCR

## Cấu hình chạy

Backend yêu cầu dịch vụ ClamD đã được nhóm cấu hình và xác minh trên 127.0.0.1. Đặt `APP_INTAKE_CLAMD_PORT` bằng cổng TCP của dịch vụ cùng máy hoặc cùng không gian mạng. Mặc định là 0. Khi không cấu hình, hệ thống dừng nhận tệp cần quét và trả HTTP 503 SCAN_UNAVAILABLE. Không có tùy chọn bỏ qua bộ quét trong bản chạy thật.

`APP_INTAKE_SCAN_TIMEOUT_MS` mặc định 5000 và nhận giá trị từ 1 đến 30000 ms cho một lần quét. Dùng giao thức [ClamD INSTREAM](https://docs.clamav.net/manual/Usage/ClamdProtocol.html) qua loopback, không truyền tên tệp hoặc đường dẫn. Kiểm tra giới hạn StreamMaxLength, MaxFileSize và MaxScanSize của dịch vụ với tệp hợp lệ 20 MiB. Xác minh việc cập nhật dữ liệu nhận diện, hạn chế truy cập cổng và thử lại với bộ mẫu an toàn được duyệt trước khi tích hợp.

Ví dụ khi dịch vụ đã được cấu hình ở cổng 3310, trong PowerShell của Backend dùng lệnh sau trước khi khởi động ứng dụng theo cấu hình của nhóm.

```powershell
$env:APP_INTAKE_CLAMD_PORT = "3310"
$env:APP_INTAKE_SCAN_TIMEOUT_MS = "5000"
```

Dùng frontend với `VITE_USE_MOCK_API=false`. Chế độ mock vẫn xem dữ liệu mẫu. Nộp mới cần Backend có quét tệp. Đã bỏ đường nộp từ giao diện mock thẳng tới AI. Các API riêng của dịch vụ Python vẫn cần được giới hạn quyền truy cập khi triển khai.

## Quyết định tiếp nhận

- Máy chủ kiểm tra dung lượng, chữ ký định dạng và tên tệp. Chỉ khi có kết quả CLEAN mới cho phép bộ đọc PDF hoặc ảnh phân tích. Backend đối chiếu SHA-256 của tệp tạm với dữ liệu đã nhận, đối chiếu lại trước khi xem và trước khi gửi đường dẫn tới OCR. Kết quả OCR không được thay thế hash đã lưu.
- `SCAN_UNAVAILABLE` áp dụng khi chưa cấu hình, hết thời gian, mất kết nối hoặc phản hồi không hợp lệ. Luồng kiểm kê dừng gọi bộ quét cho phần còn lại của lô, đánh dấu các tệp còn cần quét bằng cùng mã này. Nộp lại cả bộ sau khi dịch vụ phục hồi.
- `SCAN_REJECTED` áp dụng khi bộ quét báo nguy cơ. `UNSAFE_PDF` áp dụng khi kiểm tra cấu trúc phát hiện nội dung bị chặn. Chọn bản an toàn khác. Giao diện không mở tệp trước khi có biên nhận hợp lệ.
- Tại `/api/v1/dossiers/upload-inventory`, lô còn ít nhất một tệp tốt được lưu với HTTP 201. Mục bị cách ly có `state=QUARANTINED`, `source=SERVER`, lý do và vị trí. Không cấp fileId. Hệ thống dọn tệp tạm, không lưu bản nghi vấn để phát hành lại. Không có hàng đợi tự quét lại. Khi không nhận được tệp nào, API trả danh sách lỗi, giữ nguyên phiên bản cũ và không tạo phiên bản trống.
- Upload không có inventory và import-manifest giữ hành vi hoàn tác cả lô. Lô có trạng thái cách ly không khởi động workflow. Worker chặn cả yêu cầu chạy lại. Đọc lý do bằng GET hồ sơ theo quyền. Không xuất ZIP hoặc JSON cho phiên bản thiếu. Khi nộp lại thành công, phiên bản mới được kiểm tra riêng.
- Áp dụng V2, V3 và V4 theo thứ tự trên các bảng hiện có trước khi nhận yêu cầu. V4 thêm cột upload_request_id và chỉ mục duy nhất theo hồ sơ cho các mã khác NULL. Không tự gán kết quả quét cho hồ sơ lịch sử. Giữ nguyên kiểm soát xuất và đọc trong thời gian quay lui.

## Nộp lại và mở lại rà soát

- Khi khởi động, Backend gửi `PING` đến ClamD trên loopback và ghi cảnh báo nếu thiếu cấu hình hoặc không nhận được `PONG`. Mỗi tệp vẫn phải có kết quả quét riêng. Sau khi dịch vụ phục hồi, thử nộp tệp mẫu an toàn để xác minh.
- Giao diện chờ tối đa 150 giây cho mỗi lần nộp. Backend kiểm tra ngân sách 105 giây giữa các tệp và sau lượt xử lý cuối. Quá thời gian sẽ hủy lô và trả `BATCH_TIMEOUT`. Thao tác đọc hoặc phân tích tệp đang chạy có thể kéo dài hơn mốc kiểm tra.
- Trường tùy chọn `inventory.requestId` gồm 32 ký tự hex viết thường. Giao diện giữ mã khi thử lại cùng biểu mẫu sau lỗi mạng. Khi tải lại trang hoặc thay đổi lựa chọn, hãy kiểm tra phiên bản đã lưu trước khi nộp. Lô mới có mã mới. Nếu máy chủ đã lưu mã trên cùng hồ sơ, yêu cầu lặp trả HTTP 409 `UPLOAD_ALREADY_RECEIVED`. Phiên bản, audit tiếp nhận và quy trình OCR chỉ được tạo một lần cho mã này.
- Hồ sơ đã chốt giữ trạng thái `STALE` qua các lần bổ sung. Chỉ mở lại khi phiên bản mới nhất đủ tệp và cán bộ đã xác nhận. Giao diện gửi `expectedVersion` để từ chối thao tác nếu có bản mới trong khi cán bộ rà soát.
- JSON và ZIP chỉ lấy quyết định xác nhận cùng phiên bản và bản ghi audit được quyết định đó tham chiếu. Lịch sử đầy đủ vẫn được lưu riêng. Mỗi lần tạo bản xuất có `export_id`. Chính sách che số định danh áp dụng khi ghi nhật ký mới.
- Danh sách hỗ trợ `?page=0&size=50`. Kích thước tối đa 100. Nếu bỏ cả hai tham số, API giữ cách trả danh sách đầy đủ cho ứng dụng hiện có.

## Kiểm tra ngoại lệ hết hạn

`DossierExpiryScheduler` lấy mã hồ sơ có ngoại lệ đến hạn từ cả hai bảng ngoại lệ. Mỗi hồ sơ được kiểm tra trong một giao dịch riêng. Ngoại lệ hết hạn của phiên bản trước vẫn chuyển sang `EXPIRED`. Chỉ ngoại lệ đã duyệt của phiên bản hiện tại mới làm mất hiệu lực trạng thái `READY_FOR_CREDIT_REVIEW`.

## Kiểm tra cục bộ

Chạy từ thư mục gốc dự án, không cấu hình các biến tích hợp DB ngoài khi chạy bộ H2.

```powershell
mvn -o -B -ntp "-Dtest=ClamAvDocumentScannerTests,FileStorageServiceTests,IntakeInspectorTests,Sprint4EvidenceHttpTests,OcrCheckWorkerTest,OcrResultPersistenceServiceTest" test
node --test frontend/tests/apiAuthentication.test.js frontend/tests/intakeInventory.test.js
npm.cmd --prefix frontend run build
```

Để kiểm tra cả nhánh OCR trên Windows, trỏ `TESSERACT_CMD` đến tesseract.exe và `TESSDATA_PREFIX` đến thư mục chứa eng.traineddata và vie.traineddata trong môi trường chạy AI. Chạy `python -m pytest ai/classifier/tests`. Để kiểm tra kết nối từ Java, khởi động `python -m uvicorn ai.classifier.app:app --host 127.0.0.1 --port 8000` rồi chạy `mvn -o -B -ntp test` trong cửa sổ khác.

Bộ kiểm thử dùng dịch vụ TCP giả lập và bộ quét thay thế trong lớp thử. Cần kiểm riêng ClamD đang hoạt động, dịch vụ OCR, Camunda, SQL Server và chính sách vận hành trên môi trường tích hợp. Bộ đọc PDF và ảnh vẫn chạy trong tiến trình Java. Tệp cũ chưa được quét lại. Tính toàn vẹn của đường dẫn sau khi giao cho dịch vụ OCR phụ thuộc quyền ghi thư mục lưu trữ.
