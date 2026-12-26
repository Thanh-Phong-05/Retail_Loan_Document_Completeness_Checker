# Cấu trúc JSON phản hồi AI/OCR (`POST /api/ai/analyze` và `/api/ai/analyze-upload`)

**Phiên bản:** Sprint 5–6, nhánh `develop` / `release/v1.0`  
**Đơn vị:** UNIT AI/OCR (Lê Minh Tân)  
**Đồng bộ với:** `ai/classifier/app.py` và `ai/classifier/field_extractor.py`.

## 1. Tổng quan phản hồi

API trả về `AnalyzeResponse` gồm:
- `applicationId`, `dossierVersion`
- `results[]`: danh sách `OcrFileResult` cho từng tệp.

### Các trường của `OcrFileResult`

| Trường | Kiểu | Ghi chú |
|---|---|---|
| `fileId`, `fileName` | string | Định danh tệp |
| `sha256` | string \| null | Mã băm tệp |
| `fileStatus` | enum | `PENDING`, `VALID`, `MISSING_BACK_SIDE`, `BLURRY`, `PERIOD_GAP`, `MISSING_SIGNATURE`, `ENCRYPTED`, `CORRUPT`, `UNSUPPORTED`, `UNKNOWN`, `TIMEOUT` |
| `missingPeriod` | string \| null | Kỳ sao kê còn thiếu. Ví dụ `08/2026` khi thiếu tháng đầu trong bộ 3 kỳ có số trang in nhất quán. |
| `pageAnchor` | int \| null | Trang bắt đầu (1-based) |
| `reason` | string | Diễn giải trạng thái |
| `pages[]` | mảng `OcrPageResult` | Kết quả từng trang |
| `error` | string \| null | Mã lỗi kỹ thuật |
| `reviewHint` | string \| null | Gợi ý cần cán bộ kiểm tra tay |
| `signatureHintOnly` | bool \| null | `true` nếu chỉ gợi ý chữ ký, không khẳng định |
| `segments[]` | mảng \| null | Các đoạn tài liệu sau khi tách PDF hỗn hợp |

### Phân biệt trang lạ và cặp ảnh CCCD

Với hai tệp một trang có nhãn chưa xác định, chỉ cập nhật nhãn máy thành `NATIONAL_ID` khi bộ kiểm tra CCCD trả `VALID`, `success=true`, `validation.is_complete=true`, không báo lỗi và hai mặt trỏ đến hai vị trí khác nhau trong cặp. Chỉ số nội bộ của bộ kiểm tra là 0 và 1. Trang nguồn của từng tệp trong API vẫn là trang 1. Kết quả này không thay thế quyết định của cán bộ.

Một PDF gộp nhiều trang không phải cặp ảnh riêng. Trang chưa xác định vẫn mang nhãn `UNKNOWN` và cờ `needsReview=true`. Giữ cả trang này trong mẫu số đánh giá.

### Kỳ sao kê và ảnh mờ

Khi có tiêu đề “Kỳ sao kê”, bộ kiểm tra lấy tháng từ tiêu đề để tránh tính nhầm ngày trong nội dung giao dịch. Chỉ suy ra tháng thiếu ở đầu hoặc cuối từ số trang in khi có ít nhất hai kỳ khác nhau, mỗi trang ứng với một tháng, các vị trí nhất quán và tổng số trang bằng số tháng yêu cầu. Cần đối chiếu riêng với ngày nộp để xác nhận khoảng thời gian theo chính sách.

Với tệp đọc được nhưng bị chặn trước OCR do mờ (`BLURRY`), phản hồi giữ SHA-256 và số thứ tự từng trang. Mỗi trang mang nhãn `UNKNOWN`, `needsReview=true`, `ocrUsed=false`. Cán bộ cần đối chiếu bản gốc trước khi quyết định.

### Cấu trúc `pages[]` (`OcrPageResult`)

| Trường | Kiểu | Ghi chú |
|---|---|---|
| `pageAnchor` | int | Số trang (1-based) |
| `documentClass` | enum | `NATIONAL_ID`, `LABOR_CONTRACT`, `BANK_STATEMENT`, `LOAN_APPLICATION`, `UNKNOWN` |
| `confidence` | float | Độ tin cậy phân loại (0–1) |
| `matchedKeywords` | string[] | Từ khóa khớp |
| `ocrUsed` | bool | `true` nếu trang phải OCR |
| `needsReview` | bool | `true` nếu cần cán bộ rà soát |
| `pageHash` | string \| null | SHA-256 nội dung trang (chống trùng) |
| `isDuplicate` | bool \| null | Trang trùng lặp |
| `duplicateOf` | int \| null | Trang gốc bị trùng |
| `duplicateReason` | string \| null | `EXACT`, `FUZZY`, `ROWS` |
| `segmentIndex` | int \| null | Chỉ mục đoạn chứa trang |

### Cấu trúc `segments[]`

| Trường | Kiểu | Ghi chú |
|---|---|---|
| `documentClass` | enum | Loại tài liệu của đoạn |
| `pageStart`, `pageEnd` | int | Trang bắt đầu/kết thúc (1-based) |
| `pageCount` | int | Số trang |
| `inheritedPages` | int[] | Trang `UNKNOWN` được kế thừa lớp |
| `duplicatePages` | int[] | Trang trùng trong đoạn |
| `statementMonths` | string[] | Các kỳ sao kê (`YYYY-MM`) |
| `needsReview` | bool | Cần rà soát |
| `splitFile` | string \| null | Tên PDF đã tách (nếu có) |
| `fields[]` | mảng `FieldResult` | Tối đa 15 trường trọng yếu |

## 2. 15 trường trọng yếu (`FieldResult`)

Mỗi trường gồm:
`field`, `pageAnchor`, `raw_value`, `normalized_value`, `verified_value`, `confidence`, `needsReview`, `issue`.

| Loại giấy tờ | Các trường |
|---|---|
| `NATIONAL_ID` | `id_number`, `full_name`, `date_of_birth`, `date_of_expiry` |
| `LABOR_CONTRACT` | `employer_name`, `full_name`, `contract_type`, `monthly_salary`, `contract_end_date`, `signature_hint` |
| `BANK_STATEMENT` | `account_number`, `period_from`, `period_to` |
| `LOAN_APPLICATION` | `full_name`, `loan_amount`, `loan_term_months`, `loan_purpose`, `signature_hint` |

Quy tắc chuẩn hóa:
- `id_number`, `account_number`: luôn lưu dạng **string** để giữ số `0` đầu; `account_number` chỉ giữ 4 số cuối (`******5678`), kể cả `raw_value`.
- Ngày: `YYYY-MM-DD`. Tiền (`monthly_salary`, `loan_amount`): số nguyên VND.
- `signature_hint`: chỉ là gợi ý từ khóa, luôn `needsReview=true`, cán bộ phải mở trang cuối kiểm tra.
- Trường mờ/không chắc chắn: `normalized_value = null`, `needsReview = true`, giữ `raw_value` để cán bộ đối chiếu, **không tự đoán**.
- `verified_value` **luôn `null`** từ AI (chỉ cán bộ thẩm định mới được điền).

## 3. Ví dụ JSON thực tế

### 3.1. File chuẩn (CCCD đọc rõ, tách PDF hỗn hợp)

```json
{
  "applicationId": "APP-2026-007",
  "dossierVersion": 1,
  "results": [
    {
      "fileId": "upload-1",
      "fileName": "bo_ho_so_day_du.pdf",
      "sha256": "88d64fe313a6315f4620e3e609c8bb4d7ce0bbdf61dc6354892b22d0eb07f460",
      "fileStatus": "VALID",
      "missingPeriod": null,
      "pageAnchor": 1,
      "reason": "Tài liệu đạt các kiểm tra hiện có.",
      "error": null,
      "reviewHint": null,
      "signatureHintOnly": null,
      "pages": [
        {
          "pageAnchor": 1,
          "documentClass": "NATIONAL_ID",
          "confidence": 0.929,
          "matchedKeywords": ["citizen identity card", "cccd"],
          "ocrUsed": false,
          "needsReview": false,
          "pageHash": "7bd49342cee23eb17af32bc9bc4e9e99f09bfdd2ee2c3e5975680be7974ef543",
          "isDuplicate": false,
          "duplicateOf": null,
          "duplicateReason": null,
          "segmentIndex": 0
        }
      ],
      "segments": [
        {
          "documentClass": "NATIONAL_ID",
          "pageStart": 1,
          "pageEnd": 2,
          "pageCount": 2,
          "inheritedPages": [],
          "duplicatePages": [],
          "statementMonths": [],
          "needsReview": false,
          "fields": [
            {
              "field": "id_number",
              "pageAnchor": 1,
              "raw_value": "079099001234",
              "normalized_value": "079099001234",
              "verified_value": null,
              "confidence": 0.9,
              "needsReview": false,
              "issue": null
            },
            {
              "field": "date_of_birth",
              "pageAnchor": 1,
              "raw_value": "15/05/1995",
              "normalized_value": "1995-05-15",
              "verified_value": null,
              "confidence": 0.9,
              "needsReview": false,
              "issue": null
            }
          ]
        }
      ]
    }
  ]
}
