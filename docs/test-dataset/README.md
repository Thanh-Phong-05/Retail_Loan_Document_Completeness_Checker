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

## Gói mẫu và mốc kiểm tra

Dùng `DEMO_11_Manifest.json` làm danh mục gói Sprint 6 #4. Đối chiếu nhãn kịch bản tại đúng bước được nêu trong `check_at`. Trường `export_phase` xác định phiên bản và thời điểm xuất. Hãy giữ phản hồi HTTP hoặc nhật ký bổ sung khi chính điều kiện kiểm tra làm cho API từ chối xuất.

| Hồ sơ | Điều cần chứng minh | Tài liệu đối chiếu |
|---|---|---|
| 01 | Đủ bốn nhóm tài liệu, cán bộ xác minh các trường và chấp nhận tài liệu, bản chụp đã niêm phong | Xác nhận hoàn tất, đối chiếu nhật ký sau HTTP 202 |
| 02–03 | Thiếu mặt sau CCCD hoặc thiếu riêng kỳ 08/2026 | Trạng thái INCOMPLETE. Niêm phong vẫn có thể thành công khi hồ sơ còn thiếu chứng từ. |
| 04 | Hai tệp CCCD mờ, sao kê đủ ba kỳ | Kiểm kê cả JPG và PDF, yêu cầu xem lại CCCD |
| 05 | Trang 2 không xác định cần rà soát | REVIEW_NEEDED trước quyết định, INCOMPLETE sau khi từ chối tệp |
| 06 | Chặn PDF sai định dạng. Kiểm thử riêng nhánh máy quét từ chối | BLOCKED và QUARANTINED là hai trạng thái khác nhau. Cả hai phải chặn xuất lô thiếu. ZIP chỉ được lấy từ lần nộp sạch tiếp theo. |
| 07 | Hai phiên ghi cùng trường và revision | 200 rồi 409 VERSION_CONFLICT. Đọc lại trước khi thử tiếp. |
| 08 | Người tạo bị chặn tự duyệt | 403 khi tự duyệt, lưu quyết định của người thứ hai và đối chiếu ngoại lệ trong ZIP |
| 09 | Chính sách thay đổi làm mất hiệu lực | Chỉ dùng ZIP cũ làm lịch sử. Kiểm tra chặn cả xác nhận và xuất khi STALE. Mở lại không tự khôi phục khả năng bàn giao. |
| 10 | AI gián đoạn, vẫn xem và thao tác thủ công | Ghi nhận cảnh báo và số phút tăng thêm. Hai tệp CCCD mờ vẫn cần bổ sung. |
| 11 | Đọc ngoại tuyến bản đã niêm phong của 01 | Đối chiếu cùng mã bản chụp, SHA-256 bản chụp và từng tệp trong manifest. Mã xuất có thể khác. |

Các mã DEMO tại đây là mã gói dữ liệu. Trang 16 RFP còn yêu cầu trình diễn ngữ cảnh chưa rõ, chứng từ thay thế, trùng sao kê, tài liệu hỗn hợp, thay trang, thay manifest và các tình huống khác. Đối chiếu theo nội dung khi dùng Live_Demo_11_Scenarios_Runbook.md vì số thứ tự giữa hai danh mục khác nhau.
