# Cau truc JSON phan hoi AI/OCR (`POST /api/ai/analyze` va `/api/ai/analyze-upload`) - SPRINT 4, UNIT AI/OCR

Chua thong nhat voi Backend (Le Trong Phuc): ten truong ben duoi la **hop dong giua AI va `ExtractedFields`**.

Them vao `results[]` hien co (cac truong cu **giu nguyen**, truong moi la tuy chon nen client cu khong bi anh huong):
- `results[].pages[]`: them `pageHash`, `isDuplicate`, `duplicateOf`, `duplicateReason`, `segmentIndex`.
- `results[].segments[]`: moi.
- Neu module trich xuat loi, `segments = null` va ket qua cu van tra binh thuong.

```json
{
  "pages": [{
    "pageAnchor": 3, "pageHash": "sha256-noi-dung-trang", "documentClass": "BANK_STATEMENT",
    "ocrUsed": false, "confidence": 0.62, "needsReview": false,
    "isDuplicate": true, "duplicateOf": 1, "duplicateReason": "EXACT|FUZZY|ROWS", "segmentIndex": 0
  }],
  "segments": [{
    "documentClass": "BANK_STATEMENT", "pageStart": 1, "pageEnd": 3, "pageCount": 3,
    "inheritedPages": [], "duplicatePages": [3], "statementMonths": ["2026-07", "2026-08"],
    "needsReview": true, "splitFile": "ho_so_part01_BANK_STATEMENT_p1-3.pdf",
    "fields": [{
      "field": "id_number", "pageAnchor": 1,
      "raw_value": "079O99OO1234", "normalized_value": null, "verified_value": null,
      "confidence": 0.0, "needsReview": true, "issue": "id_number_ocr_ambiguous"
    }]
  }]
}
```

## 15 truong (field)
| Loai giay to | Truong |
|---|---|
| NATIONAL_ID | `id_number`, `full_name`, `date_of_birth`, `date_of_expiry` |
| LABOR_CONTRACT | `employer_name`, `full_name` (nguoi lao dong), `contract_type`, `monthly_salary`, `contract_end_date`, `signature_hint` |
| BANK_STATEMENT | `account_number`, `period_from`, `period_to` |
| LOAN_APPLICATION | `full_name`, `loan_amount`, `loan_term_months`, `loan_purpose`, `signature_hint` |

## Kieu & quy tac `normalized_value`
- `id_number`, `account_number`: **string** (giu so 0 dau). `account_number` chi giu 4 so cuoi (`******5678`), ca `raw_value` cung bi che (toi thieu hoa du lieu).
- Ngay: `YYYY-MM-DD`. Tien (`monthly_salary`, `loan_amount`): so nguyen VND. `loan_term_months`: so nguyen.
- `contract_type`: `FIXED_TERM | INDEFINITE | PROBATION`.
- `signature_hint`: chi la **goi y tu khoa** (`SIGNATURE_KEYWORD_PRESENT`), luon `needsReview=true`, can bo phai doi chieu.
- Mo / chuan hoa loi / `confidence < 0.7` -> `normalized_value = null`, `needsReview = true`, `raw_value` van giu de can bo xem. Khong tu doan.
- `verified_value` luon `null` tu AI.
- `issue`: `not_found | conflict | officer_must_verify | date_invalid | money_ambiguous | id_number_bad_length | id_number_ocr_ambiguous | account_number_invalid | name_invalid | ...`

## Tach trang & trung trang
- Trang lien tiep cung loai = 1 segment; sao ke doi so tai khoan = segment moi; 1 trang UNKNOWN kep giua 2 trang cung loai ke thua loai do (`inheritedClass`, `needsReview`).
- Trang sao ke trung duoc danh dau `isDuplicate` + `duplicateOf`, **khong bi xoa**, khong tinh vao `statementMonths`.
- File hong/ma hoa/khong ho tro: do `inspect_input_file` cua app.py xu ly nhu cu (ENCRYPTED / CORRUPT / UNSUPPORTED).
