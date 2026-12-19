# UNIT02-39 - Classifier phan loai 4 loai giay to

## Cai dat (Windows)
1. Cai Python 3.11+ va Tesseract (UB-Mannheim build), tick goi ngon ngu **Vietnamese**.
2. `python -m venv .venv` roi `.venv\Scripts\activate`
3. `pip install -r requirements.txt`

## Chay
    python classifier.py sample\bo1_ho_so_day_du.pdf
    python classifier.py sample --out result.json
    python evaluate.py sample sample\labels.csv
    python -m pytest -q tests

## Chay AI API cho backend/web
Tu thu muc goc repository, cai dependency:

    python -m pip install -r ai\classifier\requirements.txt

Cai Tesseract OCR rieng tren Windows va dam bao co ngon ngu Vietnamese. Sau do chay API:

    python -m ai.classifier.app

FastAPI docs: http://localhost:8000/docs. Endpoint `/api/ai/analyze` nhan `filePath`
theo request cua Spring backend (van chap nhan `storagePath` cu), va tra mot ket qua
co cung schema cho moi file: `fileId`, `fileName`, `sha256`, `fileStatus`,
`missingPeriod`, `pageAnchor`, `reason`, `pages`, `error`. `fileStatus` va
`documentClass` chi dung cac ma trong `docs/System_Status_Codes.md`; gia tri khong
ho tro duoc chuan hoa thanh `UNKNOWN`. Trang khong nhan dien duoc duoc tra ve la
`documentClass: UNKNOWN`, `needsReview: true`; khong bi bo qua. Cac truong hop
khong co `missingPeriod` tra ve `null`, va `pageAnchor` la so trang bat dau tu 1.

Che do `Local + AI OCR` cua frontend gui truc tiep cac file den
`/api/ai/analyze-upload` qua Vite proxy. Phan loai dua tren noi dung PDF/anh, khong
dua vao ten file; cac anh CCCD cung mot bo duoc gom de kiem tra du mat truoc/sau.
Khong can Spring hay Camunda cho che do demo local nay. Hay restart Vite sau khi
doi `vite.config.js`.

Neu chon `Ket noi API that`, frontend gui file den Spring. Luong OCR tu dong luc do
can Camunda, BPMN co job `ocr-check`, va worker OCR trong Spring duoc bat; endpoint
FastAPI doc lap van co the kiem tra tai `/docs`.

## Quy tac
- Phan loai TUNG TRANG; moi trang tra ve pageAnchor, documentClass, confidence, matchedKeywords, needsReview.
- Khong du bang chung hoac nhap nhang -> UNKNOWN (needsReview = true), khong ep vao 1 trong 4 loai.
- File hong/ma hoa -> `error` duoc ghi lai, khong bi bo qua.
- Tu khoa nam o `config/keywords.json` va duoc ghi bang tieng Viet co dau de de bao tri.
  Classifier chuan hoa ca tu khoa va OCR nen van khop duoc van ban co dau/khong dau.
- Cac nham lan OCR `0/O`, `1/I`, `5/S` chi duoc sua trong token co ca chu va so;
  token chi co chu so (vi du so CCCD/tai khoan) duoc giu nguyen.
- Tu khoa `strong` co trong so 3, `weak` co trong so 1. `min_score=4` va
  `min_margin=3` yeu cau co them dau hieu xac nhan; mot tu khoa don le hoac
  bang chung lan lon giua cac loai tai lieu se giu trang thai `UNKNOWN`.
- Bo vi du co dau, khong dau, OCR nham ky tu va van ban giao dich de tranh nham
  duoc kiem tra bang `python -m pytest -q tests`.

## Danh gia va xuat minh chung

Tao `labels.csv` voi mot dong cho moi trang da duoc nguoi kiem tra thu cong:

    file,page,label
    bo_ho_so.pdf,1,NATIONAL_ID
    bo_ho_so.pdf,2,LABOR_CONTRACT

Nhan phai la mot trong `NATIONAL_ID`, `LABOR_CONTRACT`, `BANK_STATEMENT`,
`LOAN_APPLICATION`; dung `UNKNOWN` cho trang ngoai pham vi ho so. Tap nhan
phai co it nhat mot trang cua moi loai giay to bat buoc. Khong sao chep nhan
doan tu classifier vao cot `label`; nhan phai doc tu tai lieu goc. De bao cao
dai dien cho kha nang tong quat, hay dung tap test doc lap voi tap da dung de
dieu chinh tu khoa/nguong. Macro F1 tinh tren bon loai giay to; `UNKNOWN` van
duoc tinh vao confusion matrix va Precision cua cac lop khi tao false positive.

Chay tu thu muc goc repo tren PowerShell:

    .\.venv\Scripts\python.exe ai\classifier\evaluate.py ai\classifier\sample ai\classifier\sample\labels.csv --report-json ai\classifier\evaluation_report.json --predictions-csv ai\classifier\predictions.csv --min-macro-f1 0.90

Lenh in Precision, Recall, F1 tung lop, Macro F1 va trang phan loai sai; JSON
luu metrics/confusion matrix/chi tiet tung trang, CSV luu nhan that va nhan du
doan. Exit code la `0` khi dat muc tieu Macro F1, `1` neu khong dat. Bo
`ai\classifier\sample\labels.csv` hien chi co 5 trang trong mot PDF mau, nen
ket qua tren bo nay la smoke test, khong thay the danh gia tren tap du lieu
thuc te doc lap.


## Sprint 4 - Trich xuat truong, tach trang, chong trung (AI/OCR - Le Minh Tan)
    python pipeline.py sample/bo1_ho_so_day_du.pdf --out result.json --split-dir out_pdf
    python -m pytest -q tests/test_extraction.py

Da gan vao `/api/ai/analyze` (`app.py`): them `results[].segments[]` va `pageHash`/`isDuplicate`/`duplicateOf` cho tung trang.
Cau truc JSON + danh sach 15 truong: `docs/ai-extraction-response.md`.

| Module | Viec |
|---|---|
| `normalizers.py` | raw -> normalized: ngay ISO, tien VND (int), CCCD (string), so tai khoan (che, string), ky han. Mo ho -> loi, khong doan |
| `field_extractor.py` | 15 truong; moi truong `raw_value` / `normalized_value` / `verified_value` (AI luon None), `pageAnchor`, `confidence`. Mo/thap tin cay -> null + `needsReview`. (Dat ten `field_extractor` de khong trung thu muc `ai/extractor/`) |
| `pipeline.py` | `analyze_pages()` (dung cho API) + CLI: phan loai -> tach segment (PDF hon hop -> tung file PDF) -> chong trung -> trich xuat |
| `dedupe.py` | `pageHash`; trang sao ke trung: EXACT / FUZZY / ROWS. Khong xoa trang, gan `duplicateOf` |
