# Đối chiếu 11 tình huống DEMO · Sprint 6

Bộ mẫu dùng để kiểm thử, chờ PO rà soát. Các PDF sao kê có nhãn mô phỏng. Số dư và giao dịch là dữ liệu tổng hợp. Không dùng các tài liệu này để xác nhận tài chính.

## Kỳ sao kê của bộ mẫu

Ngày nộp 08/11/2026 trùng với bốn đơn đăng ký vay. Bộ GroundTruth sử dụng ba tháng dương lịch đã kết thúc trước ngày nộp. Đây là giả định của bộ thử. RFP trang 7 yêu cầu bên cho vay xác định kỳ và ngày tham chiếu khi áp dụng thực tế.

| Hồ sơ | Kỳ ghi trên tiêu đề từng trang | Kỳ vọng |
|---|---|---|
| DEMO-01 | 08, 09, 10/2026 | Đủ chứng từ mẫu. Chỉ READY_FOR_CREDIT_REVIEW sau xác minh và xác nhận bàn giao |
| DEMO-02 | 08, 09, 10/2026 | INCOMPLETE do thiếu mặt sau CCCD |
| DEMO-03 | 09, 10/2026 | INCOMPLETE do thiếu kỳ 08/2026 |
| DEMO-04 | 08, 09, 10/2026 | REVIEW_NEEDED do CCCD mờ |

DEMO-03 có hai trang vật lý. Trang đầu in 2/3 và trang sau in 3/3. Trang đầu là căn cứ đối chiếu cho kỳ thiếu, còn trang tháng 8 không tồn tại. Vì vậy `pageAnchor` bằng 1 và `issuePageAnchors` rỗng. Dòng thanh toán hóa đơn tháng 8 trên sao kê tháng 9 được giữ để thử khả năng phân biệt diễn giải giao dịch với kỳ sao kê. Không suy ra kỳ từ mọi ngày xuất hiện trong tài liệu.

## Cách dùng manifest

- `files` kiểm kê tệp mẫu hoặc cấu hình trong chính thư mục của tình huống. README chỉ hướng dẫn thao tác. Tệp JSON mô tả kịch bản không phải chứng từ để tải lên.
- 05 dùng PDF gộp. 06 dùng tệp thử sai định dạng và dấu hiệu kiểm thử vô hại. Tình huống 06 có thể nộp lại bộ 01 sau khi bị chặn. Không dùng tệp sai định dạng cho luồng OCR thông thường.
- 07, 08 và 09 dùng hồ sơ nền từ 01. 10 dùng bộ 04. 11 xuất lại đúng phiên bản đã niêm phong của 01. Trường `source_dossier` và `source_bundle_sha256` liên kết đến bộ nguồn. Script SQL không nằm trong danh sách chứng từ.
- `expected_status` giữ nhãn mục tiêu của PO. `expected_completeness_status` của 01–04 dùng mã trong System_Status_Codes.md. Phân biệt trạng thái tại bước trình diễn với trạng thái tại thời điểm xuất.
- Mã SHA-256 tính trên byte thực của từng tệp. Mỗi nhóm băm danh sách sắp theo đường dẫn, mỗi dòng gồm SHA-256 dạng hex chữ thường, hai dấu cách, đường dẫn từ gốc repo dùng / và ký tự LF, mã hóa UTF-8. Tệp GroundTruth có mã băm riêng. Trạng thái `HASHED_PENDING_REVIEW` ghi nhận đã tính mã băm và đang chờ duyệt.

## Kiểm tra từ thư mục gốc

```powershell
py -B -X utf8 docs/test-dataset/verify_demo.py
```

Trong môi trường AI đã có PyMuPDF, kiểm tra thêm tiêu đề, ngày giao dịch, nhãn và số trang của bốn sao kê.

```powershell
python -B -X utf8 docs/test-dataset/verify_demo.py --pdf
```

Hai lệnh chỉ đọc bộ mẫu. Chúng không chạy OCR, không thay đổi đáp án và không xác nhận nghiệm thu hệ thống.
