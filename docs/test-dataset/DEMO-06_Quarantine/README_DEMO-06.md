# DEMO-06: Tệp nghi ngờ / cách ly an toàn
- **Mục tiêu:** Kiểm tra cơ chế Safe Intake (`DOC-03`): chặn/cách ly tệp sai định dạng (magic bytes không khớp `.pdf`) hoặc có đánh dấu kiểm tra an toàn.
- **Tệp mẫu:**
  - `DEMO-06_fake_extension_not_pdf.pdf`: File text đội lốt `.pdf` (không có header `%PDF-`).
  - `DEMO-06_safe_quarantine_marker.txt`: File text vô hại dùng để test luồng gắn nhãn `QUARANTINED`.
- **Kỳ vọng:** Hệ thống từ chối hoặc cách ly tệp, không làm crash worker OCR/AI.
