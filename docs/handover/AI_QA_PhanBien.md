# Câu hỏi phản biện thường gặp về AI/OCR (Sprint 6)

**Q1: AI có nhận diện được chữ viết tay trên giấy cam kết không?**  
A: Không. Đây là phạm vi ngoài lõi (Option INT-05). Hệ thống chỉ xử lý văn bản in/PDF có text layer; chữ viết tay chuyển cán bộ kiểm tra tay (`needsReview=true`).

**Q2: Ảnh CCCD bị mờ thì hệ thống xử lý thế nào?**  
A: Kiểm tra độ sắc nét (Laplacian). Nếu dưới ngưỡng 100 → `fileStatus="BLURRY"`, yêu cầu chụp lại hoặc nhập tay; không tự đoán số CCCD.

**Q3: AI có tự điền `verified_value` không?**  
A: Không. `verified_value` luôn `null` từ AI; chỉ cán bộ thẩm định điền sau khi đối chiếu trang gốc qua `pageAnchor`.

**Q4: Khi AI bị timeout hoặc tắt đột ngột thì API thế nào?**  
A: API bọc `ThreadPoolExecutor` với timeout `AI_BATCH_TIMEOUT_SECONDS` (mặc định 30s, override qua env). Quá hạn → trả `fileStatus="TIMEOUT"`, `error="AI_TIMEOUT"`; crash → `CORRUPT`; không văng lỗi 500, Backend vẫn hoạt động để chuyển thẩm định thủ công.

**Q5: Tốc độ OCR có đạt dưới 3 giây/trang không?**  
A: Có. Benchmark 7 file mẫu ở Sprint 5: chậm nhất 0.813s/trang, các file khác 0.006–0.335s/trang (`docs/handover/benchmark_ocr_speed.md`).

**Q6: Độ chính xác đang đo trên dữ liệu nào?**  
A: Bộ dữ liệu tổng hợp (60 ca Việt Nam + mẫu nội bộ). Cần 400 hồ sơ thật từ ngân hàng (EVAL-01..03) để nghiệm thu thương mại.