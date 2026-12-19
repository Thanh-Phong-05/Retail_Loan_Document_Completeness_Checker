import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).parent.parent))
import pytest
from normalizers import (normalize_date, normalize_money, normalize_id_number,
                         normalize_term_months, normalize_gender, normalize_name, fold)
from field_extractor import extract_fields, merge_document_fields
from dedupe import find_duplicates, transaction_rows
from pipeline import build_segments, process_file


# ---------- normalizers ----------
def test_fold_keeps_length():
    s = "Nguyễn Đức Ấn ĐÃ"
    assert fold(s) == "nguyen duc an da" and len(fold(s)) == len(s)


@pytest.mark.parametrize("raw,exp", [
    ("01/01/1995", "1995-01-01"), ("1-1-1995", "1995-01-01"),
    ("Ngày 5 tháng 8 năm 2026", "2026-08-05"), ("31.12.2026", "2026-12-31"),
])
def test_date_ok(raw, exp):
    assert normalize_date(raw) == (exp, None)


def test_date_invalid_is_error_not_guess():
    assert normalize_date("31/02/2026") == (None, "date_invalid")
    assert normalize_date("abc")[0] is None


@pytest.mark.parametrize("raw,exp", [
    ("20.000.000", 20_000_000), ("20.000.000 đồng", 20_000_000), ("100,000,000", 100_000_000),
    ("20 triệu", 20_000_000), ("1,5 triệu", 1_500_000), ("1.000.000,50", 1_000_000),
])
def test_money_ok(raw, exp):
    assert normalize_money(raw) == (exp, None)


def test_money_ambiguous_not_guessed():
    assert normalize_money("1.5") == (None, "money_ambiguous")


def test_id_number():
    assert normalize_id_number("012 345 678 901") == ("012345678901", None)
    assert normalize_id_number("0123456") == (None, "id_number_bad_length")


def test_term_gender_name():
    assert normalize_term_months("1 năm 6 tháng")[0] == 18
    assert normalize_term_months("36 tháng")[0] == 36
    assert normalize_gender("Nữ")[0] == "FEMALE"
    assert normalize_name("  Nguyễn   Văn  A ")[0] == "NGUYỄN VĂN A"
    assert normalize_name("A123")[1] == "name_invalid"


# ---------- extractor ----------
def test_three_layer_fields_and_verified_is_none():
    txt = "Căn cước công dân\nSố định danh cá nhân: 012 345 678 901\nHọ và tên: Nguyễn Văn A\nNgày sinh: 01/01/1995\nGiới tính: Nam"
    f = {x["field"]: x for x in extract_fields(txt, "NATIONAL_ID")}
    assert f["id_number"]["raw_value"] == "012 345 678 901"
    assert f["id_number"]["normalized_value"] == "012345678901"
    assert f["date_of_birth"]["normalized_value"] == "1995-01-01"
    assert all(x["verified_value"] is None for x in f.values())   # AI khong tu hop thuc hoa
    assert f["date_of_expiry"]["issue"] == "not_found" and f["date_of_expiry"]["needsReview"]


def test_value_on_next_line():
    f = {x["field"]: x for x in extract_fields("Có giá trị đến\n01/01/2035", "NATIONAL_ID")}
    assert f["date_of_expiry"]["normalized_value"] == "2035-01-01"


def test_normalize_failure_flags_review_keeps_raw():
    f = {x["field"]: x for x in extract_fields("Ngày sinh: 31/02/1995", "NATIONAL_ID")}
    d = f["date_of_birth"]
    assert d["raw_value"] == "31/02/1995" and d["normalized_value"] is None and d["needsReview"]


def test_loan_applicant_not_confused_with_signature_line():
    f = {x["field"]: x for x in extract_fields("Số tiền vay: 100.000.000\nNgười vay ký tên", "LOAN_APPLICATION")}
    assert f["full_name"]["raw_value"] is None
    assert f["loan_amount"]["normalized_value"] == 100_000_000


def test_merge_conflict_flagged():
    a = {"field": "x", "normalized_value": "1", "confidence": 0.9, "needsReview": False, "issue": None}
    b = {"field": "x", "normalized_value": "2", "confidence": 0.5, "needsReview": False, "issue": None}
    m = merge_document_fields([a, b])[0]
    assert m["normalized_value"] == "1" and m["issue"] == "conflict" and m["needsReview"]


# ---------- dedupe ----------
PAGE_A = ("SAO KE TAI KHOAN\nSo tai khoan: 123456789\n"
          "10/07/2026 Ghi co luong 20.000.000\n15/07/2026 Ghi no 500.000\n20/07/2026 Ghi no 1.200.000\n")


def _pg(n, text, cls="BANK_STATEMENT", f="a.pdf"):
    return {"file": f, "page": n, "documentClass": cls, "text": text}


def test_exact_duplicate():
    d = find_duplicates([_pg(1, PAGE_A), _pg(2, PAGE_A)])
    assert d[("a.pdf", 2)]["reason"] == "EXACT" and ("a.pdf", 1) not in d


def test_ocr_noise_still_duplicate_via_rows():
    noisy = PAGE_A.replace("Ghi co", "Ghi c0").replace("SAO KE", "SA0 KE")
    d = find_duplicates([_pg(1, PAGE_A), _pg(2, noisy)])
    assert ("a.pdf", 2) in d


def test_different_months_not_duplicate():
    other = ("SAO KE TAI KHOAN\nSo tai khoan: 123456789\n"
             "10/08/2026 Ghi co luong 20.000.000\n16/08/2026 Ghi no 700.000\n22/08/2026 Ghi no 900.000\n")
    assert find_duplicates([_pg(1, PAGE_A), _pg(2, other)]) == {}


def test_same_rows_different_account_not_duplicate():
    other = PAGE_A.replace("123456789", "987654321")
    d = find_duplicates([_pg(1, PAGE_A), _pg(2, other.replace("SAO KE", "BANG SAO KE"))])
    assert ("a.pdf", 2) not in d or d[("a.pdf", 2)]["reason"] != "ROWS"


def test_only_bank_statements_checked():
    assert find_duplicates([_pg(1, PAGE_A, "NATIONAL_ID"), _pg(2, PAGE_A, "NATIONAL_ID")]) == {}


def test_transaction_rows():
    assert "2026-07-10|20000000" in transaction_rows(PAGE_A)


# ---------- splitter ----------
def _p(n, cls, text=""):
    return {"page": n, "documentClass": cls, "text": text}


def test_segments_split_on_class_change():
    segs = build_segments([_p(1, "NATIONAL_ID"), _p(2, "BANK_STATEMENT"), _p(3, "BANK_STATEMENT"),
                           _p(4, "LOAN_APPLICATION")])
    assert [(s["documentClass"], s["pageStart"], s["pageEnd"]) for s in segs] == [
        ("NATIONAL_ID", 1, 1), ("BANK_STATEMENT", 2, 3), ("LOAN_APPLICATION", 4, 4)]


def test_unknown_between_same_class_is_inherited_and_flagged():
    segs = build_segments([_p(1, "BANK_STATEMENT"), _p(2, "UNKNOWN"), _p(3, "BANK_STATEMENT")])
    assert len(segs) == 1 and segs[0]["inheritedPages"] == [2]


def test_unknown_at_boundary_stays_unknown():
    segs = build_segments([_p(1, "NATIONAL_ID"), _p(2, "UNKNOWN"), _p(3, "BANK_STATEMENT")])
    assert [s["documentClass"] for s in segs] == ["NATIONAL_ID", "UNKNOWN", "BANK_STATEMENT"]


def test_two_statements_different_accounts_split():
    a = _p(1, "BANK_STATEMENT", "So tai khoan: 111111111")
    b = _p(2, "BANK_STATEMENT", "So tai khoan: 222222222")
    assert len(build_segments([a, b])) == 2


# ---------- end-to-end ----------
def _make_pdf(path, pages):
    import fitz
    doc = fitz.open()
    for text in pages:
        doc.new_page().insert_text((50, 80), text, fontsize=11)
    doc.save(path)
    doc.close()


def test_mixed_pdf_split_and_dedupe_end_to_end(tmp_path):
    src = tmp_path / "mix.pdf"
    _make_pdf(src, [
        "CAN CUOC CONG DAN\nSo dinh danh ca nhan: 012345678901\nNgay sinh: 01/01/1995",
        PAGE_A, PAGE_A,                                    # trang sao ke bi nop 2 lan
        "DON DE NGHI VAY VON\nSo tien vay: 100.000.000\nMuc dich vay: tieu dung\nThoi han vay: 36 thang",
    ])
    r = process_file(src, split_dir=tmp_path / "out")
    assert r["error"] is None
    assert [s["documentClass"] for s in r["segments"]] == ["NATIONAL_ID", "BANK_STATEMENT", "LOAN_APPLICATION"]
    st = r["segments"][1]
    assert st["duplicatePages"] == [3] and st["statementMonths"] == ["2026-07"]
    assert r["pages"][2]["isDuplicate"] and r["pages"][2]["duplicateOf"] == 2
    loan = {f["field"]: f for f in r["segments"][2]["fields"]}
    assert loan["loan_term_months"]["normalized_value"] == 36
    assert len(list((tmp_path / "out").glob("*.pdf"))) == 3


def test_broken_file_still_reported(tmp_path):
    bad = tmp_path / "hong.pdf"
    bad.write_bytes(b"not a pdf")
    r = process_file(bad)
    assert r["error"] and r["segments"] == []


# ---------- tieu chi nghiem thu theo task (SPRINT 4, muc 7) ----------
def test_cccd_leading_zero_kept_as_string():
    f = {x["field"]: x for x in extract_fields("So dinh danh ca nhan: 079099001234", "NATIONAL_ID")}
    assert f["id_number"]["normalized_value"] == "079099001234"
    assert isinstance(f["id_number"]["normalized_value"], str)


def test_ocr_confusable_id_is_null_with_review_not_guessed():
    f = {x["field"]: x for x in extract_fields("So dinh danh ca nhan: 079O99OO1234", "NATIONAL_ID", ocr_used=True)}
    d = f["id_number"]
    assert d["raw_value"] == "079O99OO1234" and d["normalized_value"] is None
    assert d["needsReview"] and d["issue"] == "id_number_ocr_ambiguous"


def test_account_number_masked_and_string():
    f = {x["field"]: x for x in extract_fields("So tai khoan: 0012345678", "BANK_STATEMENT")}
    assert f["account_number"]["normalized_value"] == "******5678"
    assert "0012" not in f["account_number"]["raw_value"]            # toi thieu hoa du lieu


def test_low_confidence_garbled_ocr_returns_null():
    f = {x["field"]: x for x in extract_fields("Ho va ten: N@#uy~~ V%n ^A", "NATIONAL_ID", ocr_used=True)}
    assert f["full_name"]["normalized_value"] is None and f["full_name"]["needsReview"]


def test_contract_type_and_signature_hint():
    txt = "HOP DONG LAO DONG\nLoai hop dong: khong xac dinh thoi han\nKy, dong dau"
    f = {x["field"]: x for x in extract_fields(txt, "LABOR_CONTRACT")}
    assert f["contract_type"]["normalized_value"] == "INDEFINITE"
    s = f["signature_hint"]
    assert s["isHint"] and s["needsReview"] and s["issue"] == "officer_must_verify"
    assert extract_fields("xac dinh thoi han", "LABOR_CONTRACT")[2]["normalized_value"] == "FIXED_TERM"


def test_at_most_15_distinct_fields_and_pageAnchor():
    from field_extractor import FIELD_SPECS
    assert len({s[0] for v in FIELD_SPECS.values() for s in v}) <= 15
    assert extract_fields("Ngay sinh: 01/01/1995", "NATIONAL_ID", page_no=7)[0]["pageAnchor"] == 7


def test_cccd_plus_labor_contract_pdf_gives_two_segments(tmp_path):
    src = tmp_path / "gop.pdf"
    _make_pdf(src, ["CAN CUOC CONG DAN\nSo dinh danh ca nhan: 012345678901\nNgay sinh: 01/01/1995",
                    "CAN CUOC CONG DAN\nDac diem nhan dang: seo cham cach mep mat",
                    "HOP DONG LAO DONG\nNguoi lao dong: Nguyen Van A\nMuc luong: 20.000.000"])
    r = process_file(src)
    assert [(s["documentClass"], s["pageStart"], s["pageEnd"]) for s in r["segments"]] == [
        ("NATIONAL_ID", 1, 2), ("LABOR_CONTRACT", 3, 3)]


def test_statement_3_pages_page3_repeats_page1_counts_2_months(tmp_path):
    aug = ("SAO KE TAI KHOAN\nSo tai khoan: 123456789\n"
           "10/08/2026 Ghi co luong 20.000.000\n16/08/2026 Ghi no 700.000\n22/08/2026 Ghi no 900.000\n")
    src = tmp_path / "sk.pdf"
    _make_pdf(src, [PAGE_A, aug, PAGE_A])
    r = process_file(src)
    st = r["segments"][0]
    assert st["duplicatePages"] == [3] and st["statementMonths"] == ["2026-07", "2026-08"]
    assert r["pages"][2]["duplicateOf"] == 1 and r["pages"][2]["pageHash"] == r["pages"][0]["pageHash"]


# ---------- tich hop vao API ai/classifier/app.py (SPRINT 4) ----------
def test_api_response_carries_segments_and_page_extras():
    sys.path.insert(0, str(Path(__file__).resolve().parents[3]))
    from types import SimpleNamespace
    from ai.classifier import app as analyzer_app
    file = SimpleNamespace(fileId="f1", fileName="don.pdf", filePath="don.pdf")
    analysis = {"fileId": "f1", "fileName": "don.pdf", "sha256": "x", "error": None, "pages": [
        {"pageAnchor": 1, "documentClass": "LOAN_APPLICATION", "confidence": 0.8, "matchedKeywords": [],
         "ocrUsed": False, "needsReview": False,
         "text": "DON DE NGHI VAY VON\nSo tien vay: 100.000.000\nThoi han vay: 36 thang\nMuc dich vay: tieu dung"}]}
    res = analyzer_app._analyze_files([file], [analysis])[0]
    assert res.segments and res.segments[0]["documentClass"] == "LOAN_APPLICATION"
    loan = {f["field"]: f for f in res.segments[0]["fields"]}
    assert loan["loan_amount"]["normalized_value"] == 100_000_000
    assert loan["loan_amount"]["verified_value"] is None
    assert res.pages[0].pageHash and res.pages[0].isDuplicate is False


def test_api_still_works_when_extraction_crashes(monkeypatch):
    sys.path.insert(0, str(Path(__file__).resolve().parents[3]))
    from types import SimpleNamespace
    from ai.classifier import app as analyzer_app
    monkeypatch.setattr(analyzer_app, "analyze_pages", lambda pages: 1 / 0)
    file = SimpleNamespace(fileId="f1", fileName="a.pdf", filePath="a.pdf")
    analysis = {"fileId": "f1", "fileName": "a.pdf", "sha256": "x", "error": None, "pages": [
        {"pageAnchor": 1, "documentClass": "LOAN_APPLICATION", "confidence": 0.8, "matchedKeywords": [],
         "ocrUsed": False, "needsReview": False, "text": "so tien vay"}]}
    res = analyzer_app._analyze_files([file], [analysis])[0]
    assert res.segments is None and res.pages[0].documentClass == "LOAN_APPLICATION"
