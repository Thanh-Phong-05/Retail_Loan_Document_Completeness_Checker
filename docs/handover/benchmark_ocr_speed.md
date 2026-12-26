# Báo cáo benchmark tốc độ OCR/trích xuất AI (Sprint 5 - Task #9)

- Ngưỡng yêu cầu: < 3.0s/trang
- Số file kiểm thử: 7

| File | Số trang | Tổng (s) | Giây/trang | Đạt |
|---|---:|---:|---:|---|
| 1.pdf | 2 | 1.625 | 0.813 | ✅ |
| 2.pdf | 2 | 0.016 | 0.008 | ✅ |
| 3.pdf | 3 | 0.022 | 0.007 | ✅ |
| 4.pdf | 2 | 0.011 | 0.006 | ✅ |
| bo_ho_so_day_du.pdf | 4 | 1.338 | 0.335 | ✅ |
| sao_ke_trung_trang.pdf | 4 | 0.024 | 0.006 | ✅ |
| trang_la.pdf | 1 | 0.312 | 0.312 | ✅ |

File JSON chi tiết: `benchmark_ocr_speed.json`

---

## 2. Benchmark HTTP API sau tối ưu (Sprint 5, task8)

### 2.1. Mục tiêu

Kiểm tra hiệu năng xử lý OCR/AI thông qua API `POST /api/ai/analyze`, sử dụng cùng bộ dữ liệu Bo1 gồm 4 tài liệu, tổng cộng 9 trang.

Ngưỡng đánh giá: **dưới 3,0 giây/trang**.

### 2.2. Thay đổi tối ưu

Trước tối ưu, endpoint FastAPI gọi trực tiếp `_run_safe_batch()` bên trong hàm `async`. Quá trình xử lý OCR đồng bộ có thể chặn event loop, ảnh hưởng đến các request đồng thời.

Đã chuyển phần xử lý batch sang `run_in_threadpool()` tại hai endpoint:
- `POST /api/ai/analyze`
- `POST /api/ai/analyze-upload`

Mục tiêu là không chặn event loop trong thời gian xử lý OCR.

### 2.3. Kết quả kiểm thử 2 request đồng thời sau tối ưu

| Lượt | Request | Tổng thời gian (s) | Số file | Số trang | Giây/trang | Kết quả |
|---|---:|---:|---:|---:|---:|---|
| 1 | 1 | 20.721 | 4 | 9 | 2.302 | PASS |
| 1 | 2 | 24.160 | 4 | 9 | 2.684 | PASS |
| 2 | 1 | 22.217 | 4 | 9 | 2.469 | PASS |
| 2 | 2 | 24.959 | 4 | 9 | 2.773 | PASS |
| 3 | 1 | 22.164 | 4 | 9 | 2.463 | PASS |
| 3 | 2 | 25.117 | 4 | 9 | 2.791 | PASS |

**Tổng hợp:**
- Số request: 6.
- Số kết quả file: 24.
- Tổng số trang: 54.
- Số request đạt: 6/6.
- Thời gian trung bình: 2.580 giây/trang.
- Thời gian cao nhất: 2.791 giây/trang.
- Không ghi nhận file có trạng thái không hợp lệ trong các lượt benchmark.

Kết quả: **PASS – tất cả request đều đạt ngưỡng dưới 3,0 giây/trang.**

### 2.4. Kiểm thử stress bổ sung với 3 request đồng thời

Thực hiện thêm 3 lượt, mỗi lượt có 3 request đồng thời.

| Lượt | Request 1 | Request 2 | Request 3 |
|---|---:|---:|---:|
| 1 | 4.341 – FAIL | 3.774 – FAIL | 2.974 – PASS |
| 2 | 2.869 – PASS | 3.933 – FAIL | 3.288 – FAIL |
| 3 | 2.693 – PASS | 3.569 – FAIL | 3.010 – FAIL |

Đơn vị: giây/trang.

Tổng hợp:
- Số request: 9.
- Số request đạt: 3/9.
- Số request không đạt: 6/9.
- Số trang xử lý: 81.
- Không ghi nhận file có trạng thái không hợp lệ.

Đây là stress test bổ sung để khảo sát khả năng chịu tải ở mức 3 request đồng thời. Tài liệu yêu cầu hiện có chưa xác định 3 request đồng thời là mức tải nghiệm thu bắt buộc, vì vậy kết quả này được ghi nhận như giới hạn hiệu năng quan sát được, không thay thế tiêu chí benchmark OCR dưới 3,0 giây/trang.

### 2.5. So sánh trước và sau tối ưu

Trong 3 lượt kiểm thử 2 request đồng thời trước tối ưu, request thứ hai có thời gian lần lượt:
- 3.909 giây/trang.
- 3.475 giây/trang.
- 3.278 giây/trang.

Sau tối ưu, request thứ hai có thời gian:
- 2.684 giây/trang.
- 2.773 giây/trang.
- 2.791 giây/trang.

Thời gian trung bình của request thứ hai giảm từ khoảng 3.554 xuống 2.749 giây/trang, tương đương cải thiện khoảng 22,6%.

### 2.6. Kết luận NFR-02

**PASS trong phạm vi tiêu chí hiệu năng OCR/API đã kiểm thử.**

Benchmark HTTP API sau tối ưu đạt ngưỡng dưới 3,0 giây/trang trong cả 6/6 request ở mức 2 request đồng thời trên bộ dữ liệu Bo1.

Giới hạn của kết quả:
- Bộ dữ liệu benchmark HTTP API hiện tại gồm 4 tài liệu, 9 trang/hồ sơ; chưa đại diện cho mọi loại hồ sơ và mọi kích thước PDF.
- Thời gian đo là thời gian xử lý tổng thể ở API, chưa tách riêng thời gian OCR và Rules.
- Stress test 3 request đồng thời cho thấy hệ thống chưa duy trì được ngưỡng dưới 3,0 giây/trang ổn định ở mức tải này.

**Phân biệt với CAT-05:** CAT-05 vẫn cần benchmark toàn bộ luồng xử lý hồ sơ trên hạ tầng pilot để xác minh mục tiêu 33 hồ sơ/giờ. Kết quả OCR/API ở đây không được dùng thay thế cho phép đo throughput toàn hệ thống.

