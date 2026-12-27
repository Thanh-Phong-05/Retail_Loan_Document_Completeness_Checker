# Sprint 6 · Đào Quốc Thanh · 11 gói bằng chứng mẫu

Mở [chỉ mục ngoại tuyến](index.html) sau khi tải cả thư mục. Trên GitHub, có thể chọn trực tiếp từng báo cáo và ZIP trong bảng dưới đây.

Ngày 27/12/2026 · Lượt 20261227-063758 · Dữ liệu mô phỏng · Chính sách thử LAB-ONLY-01

| Kịch bản | Trạng thái khi xuất | Bản xem nhanh | Gói API gốc |
|---|---|---|---|
| DEMO-01 · Hồ sơ chuẩn đủ 4 giấy tờ (READY) | READY_FOR_CREDIT_REVIEW | [PDF](preview/DEMO-01/readiness_report.pdf) | [ZIP](DEMO-01.zip) |
| DEMO-02 · Thiếu mặt sau CCCD | INCOMPLETE | [PDF](preview/DEMO-02/readiness_report.pdf) | [ZIP](DEMO-02.zip) |
| DEMO-03 · Thiếu sao kê lương tháng 8 | INCOMPLETE | [PDF](preview/DEMO-03/readiness_report.pdf) | [ZIP](DEMO-03.zip) |
| DEMO-04 · Ảnh CCCD mờ / chất lượng thấp | REVIEW_NEEDED | [PDF](preview/DEMO-04/readiness_report.pdf) | [ZIP](DEMO-04.zip) |
| DEMO-05 · Trang lạ trong PDF gộp | REVIEW_NEEDED | [PDF](preview/DEMO-05/readiness_report.pdf) | [ZIP](DEMO-05.zip) |
| DEMO-06 · Tệp nghi ngờ / cách ly an toàn | REVIEW_NEEDED | [PDF](preview/DEMO-06/readiness_report.pdf) | [ZIP](DEMO-06.zip) |
| DEMO-07 · Xung đột phiên bản đồng thời (409 Conflict) | REVIEW_NEEDED | [PDF](preview/DEMO-07/readiness_report.pdf) | [ZIP](DEMO-07.zip) |
| DEMO-08 · Chặn tự duyệt ngoại lệ (403 Maker-Checker) | REVIEW_NEEDED | [PDF](preview/DEMO-08/readiness_report.pdf) | [ZIP](DEMO-08.zip) |
| DEMO-09 · Chuyển STALE khi đổi chính sách | READY_FOR_CREDIT_REVIEW | [PDF](preview/DEMO-09/readiness_report.pdf) | [ZIP](DEMO-09.zip) |
| DEMO-10 · AI gián đoạn (Manual Fallback / Degraded Mode) | REVIEW_NEEDED | [PDF](preview/DEMO-10/readiness_report.pdf) | [ZIP](DEMO-10.zip) |
| DEMO-11 · Xuất gói bằng chứng .zip ngoại tuyến | READY_FOR_CREDIT_REVIEW | [PDF](preview/DEMO-11/readiness_report.pdf) | [ZIP](DEMO-11.zip) |

## Cách đọc kết quả

- Mỗi ZIP gốc của API 1.3 chứa manifest.json, evidence.json, evidence.csv và report.docx. Bản PDF đặt riêng trong preview được tạo từ DOCX để giữ nguyên byte và SHA-256 của ZIP. Mở các báo cáo ngoại tuyến được. Liên kết về tệp nguồn chỉ hoạt động trong môi trường gốc có phân quyền.
- Chỉ mục ghi rõ thời điểm xuất của mỗi ca. DEMO-05 xuất trước quyết định của cán bộ. DEMO-06 xuất sau khi nộp lại đủ tệp sạch. DEMO-09 là bản lịch sử trước khi thay đổi chính sách làm hồ sơ chuyển sang STALE. DEMO-11 dùng lại bản chụp niêm phong của DEMO-01. Có 10 mã hồ sơ trong 11 lần xuất.
- Các quyết định kiểm thử được mô phỏng qua API. Phạm vi là 11 bộ dữ liệu Sprint 6. Số thứ tự kịch bản trình diễn ở trang 16 RFP có thể khác. Kết quả chỉ hỗ trợ rà soát tính đầy đủ, không thay thế phê duyệt tín dụng, nghiệm thu bản phát hành hay đánh giá độc lập trên hồ sơ thật.

## Kiểm tra toàn vẹn

Từ thư mục này, chạy **python -B -X utf8 verify_packages.py** với Python 3.10 trở lên. Công cụ dùng thư viện chuẩn và không cần mạng. Công cụ kiểm tra nội dung ZIP, mã băm, dữ liệu JSON và CSV, báo cáo tiếng Việt, liên kết nguồn, thứ tự trang và bản chụp. Có thể đối chiếu mã băm từng tệp trong [SHA256SUMS.txt](SHA256SUMS.txt).
