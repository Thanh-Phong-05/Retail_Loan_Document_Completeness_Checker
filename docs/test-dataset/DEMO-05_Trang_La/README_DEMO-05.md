# DEMO-05: Trang lạ trong PDF gộp
- **Mục tiêu:** Kiểm tra khả năng tách trang và gắn cờ `NEEDS_REVIEW` / `UNKNOWN_PAGE` khi file PDF gộp có trang không thuộc 4 loại giấy tờ chuẩn.
- **Tệp mẫu:** `DEMO-05_merged_with_unknown_page.pdf` (có thể dùng kèm `ai/classifier/sample/trang_la.pdf` sẵn trong repo).
- **Kỳ vọng:** Hệ thống không bỏ sót trang 2, giữ trong mẫu số kiểm kê và gắn cờ cần cán bộ rà soát.

## Kiểm tra từ PDF đến bàn giao

1. Tải PDF gốc lên trong phiên bản mới. Kiểm kê phải có đúng hai trang, đánh số 1 và 2.
2. Đối chiếu trang 2 với hóa đơn điện. Trang này phải có `documentClass=UNKNOWN`, `pageAnchor=2` và `needsReview=true`. Cờ này thể hiện mục tiêu `UNKNOWN_PAGE` trong kịch bản.
3. Trang 1 đồng thời nhắc đến hợp đồng, CCCD và đơn vay. Nếu chưa đủ căn cứ phân loại, giữ trang đó ở trạng thái cần rà soát. Không lấy tên tệp hay chữ “MOCK” làm căn cứ xác nhận.
4. Khi chỉ còn vấn đề chưa phân loại, trạng thái hồ sơ trong API là `REVIEW_NEEDED` (mục tiêu `NEEDS_REVIEW` của manifest). Đây là bước phân loại trước khi cán bộ xác minh đủ chứng từ. Nếu có bằng chứng thiếu rõ ràng như `PERIOD_GAP` hoặc `MISSING_BACK_SIDE`, hồ sơ vẫn `INCOMPLETE`.
5. Kiểm tra yêu cầu xác nhận khi chưa đủ điều kiện bị từ chối HTTP 409 và không tạo sự kiện `DOSSIER_CONFIRMED`. Đối chiếu hai trang trong dữ liệu OCR đã lưu. Trong bản xuất 1.3, kiểm tra `documents[].pages` và liên kết đến trang 2. Lưu bản xuất trước quyết định để minh họa `REVIEW_NEEDED`. Sau khi cán bộ từ chối tệp, kiểm tra trạng thái `INCOMPLETE`.
