import asyncio
import re
import unicodedata
from pathlib import Path
from typing import Optional

import cv2
import numpy as np
import pytest

from ai.classifier import app as classifier_app
from ai.classifier.app import AnalyzeRequest, FileData, analyze_dossier
from ai.classifier.statement_contract_checker import StatementContractChecker


# ---------------------------------------------------------------------------
# Helpers for Vietnamese localization & validation rules
# ---------------------------------------------------------------------------

def _normalize_vn(text: str) -> str:
    if not text:
        return ""
    text = unicodedata.normalize("NFC", text)
    text = text.replace("\u0111", "đ").replace("\u0110", "Đ")
    text = re.sub(r"\s+", " ", text).strip()
    return text


def _strip_vn_accents(text: str) -> str:
    norm = _normalize_vn(text)
    norm = norm.replace("đ", "d").replace("Đ", "D")
    nfd = unicodedata.normalize("NFD", norm)
    return "".join(ch for ch in nfd if unicodedata.category(ch) != "Mn")


def _validate_cccd(raw: str) -> Optional[str]:
    digits = re.sub(r"\D", "", raw or "")
    if len(digits) != 12 or digits.startswith("000"):
        return None
    return digits


def _parse_vn_date(raw: str) -> Optional[str]:
    s = (raw or "").strip()
    m = re.fullmatch(r"(\d{1,2})/(\d{1,2})/(\d{4})", s)
    if not m:
        return None
    d, mo, y = int(m.group(1)), int(m.group(2)), int(m.group(3))
    if not (1900 <= y <= 2100 and 1 <= mo <= 12):
        return None
    days_in_month = [31, 29 if (y % 4 == 0 and (y % 100 != 0 or y % 400 == 0)) else 28,
                     31, 30, 31, 30, 31, 31, 30, 31, 30, 31]
    if not (1 <= d <= days_in_month[mo - 1]):
        return None
    return f"{d:02d}/{mo:02d}/{y}"


def _parse_vnd_amount(raw: str) -> Optional[int]:
    if not raw:
        return None
    cleaned = raw.upper().replace("VNĐ", "").replace("VND", "").replace("Đ", "").strip()
    cleaned = cleaned.replace(".", "").replace(",", "").replace(" ", "")
    if not cleaned.isdigit():
        return None
    return int(cleaned)


def _check_admin_unit_mismatch(addr_a: str, addr_b: str) -> dict:
    """Flag administrative unit rename/mismatch for human review instead of auto-rejecting."""
    norm_a = _strip_vn_accents(addr_a).lower()
    norm_b = _strip_vn_accents(addr_b).lower()
    if norm_a == norm_b:
        return {"mismatch": False, "flag_for_review": False}
    return {"mismatch": True, "flag_for_review": True}


# ---------------------------------------------------------------------------
# 1. Vietnamese names & accent normalization (10 cases)
# ---------------------------------------------------------------------------

@pytest.mark.parametrize(
    "raw,expected",
    [
        ("  Nguyễn   Văn   An  ", "Nguyễn Văn An"),
        ("Trần Thị Đẹp", "Trần Thị Đẹp"),
        ("LÊ HOÀNG ĐỨC", "LÊ HOÀNG ĐỨC"),
        ("Phạm\tQuốc\nBảo", "Phạm Quốc Bảo"),
        ("Võ Minh Thư", "Võ Minh Thư"),
        ("Đặng Quốc Huy", "Đặng Quốc Huy"),
        ("Ngô Trương Tín", "Ngô Trương Tín"),
        ("Huỳnh Thị Ánh Tuyết", "Huỳnh Thị Ánh Tuyết"),
        ("Bùi Gia Hưng", "Bùi Gia Hưng"),
        ("Đỗ Thanh Phương", "Đỗ Thanh Phương"),
    ],
)
def test_vn_name_normalization(raw, expected):
    assert _normalize_vn(raw) == expected


# ---------------------------------------------------------------------------
# 2. Accent stripping (5 cases)
# ---------------------------------------------------------------------------

@pytest.mark.parametrize(
    "raw,expected",
    [
        ("Nguyễn Văn A", "Nguyen Van A"),
        ("Đường Điện Biên Phủ", "Duong Dien Bien Phu"),
        ("Bình Thạnh, TP. Hồ Chí Minh", "Binh Thanh, TP. Ho Chi Minh"),
        ("Đà Nẵng", "Da Nang"),
        ("Hợp đồng tín dụng", "Hop dong tin dung"),
    ],
)
def test_vn_strip_accents(raw, expected):
    assert _strip_vn_accents(raw) == expected


# ---------------------------------------------------------------------------
# 3. CCCD 12-digit validation (8 cases)
# ---------------------------------------------------------------------------

@pytest.mark.parametrize(
    "raw,expected",
    [
        ("079204001234", "079204001234"),
        ("001203004567", "001203004567"),
        ("079 204 001 234", "079204001234"),
        ("000204001234", None),
        ("123456789", None),
        ("0792040012345", None),
        ("07920400ABCD", None),
        ("", None),
    ],
)
def test_vn_cccd_validation(raw, expected):
    assert _validate_cccd(raw) == expected


# ---------------------------------------------------------------------------
# 4. Vietnamese date parsing DD/MM/YYYY (10 cases)
# ---------------------------------------------------------------------------

@pytest.mark.parametrize(
    "raw,expected",
    [
        ("01/01/2000", "01/01/2000"),
        ("29/02/2024", "29/02/2024"),
        ("29/02/2023", None),
        ("30/02/2024", None),
        ("31/04/2026", None),
        ("15/13/2026", None),
        ("00/05/2026", None),
        ("5/9/2026", "05/09/2026"),
        ("23/12/2026", "23/12/2026"),
        ("2026-12-23", None),
    ],
)
def test_vn_date_parsing(raw, expected):
    assert _parse_vn_date(raw) == expected


# ---------------------------------------------------------------------------
# 5. VND currency parsing (8 cases)
# ---------------------------------------------------------------------------

@pytest.mark.parametrize(
    "raw,expected",
    [
        ("1.000.000 VNĐ", 1000000),
        ("15,500,000 đ", 15500000),
        ("25000000 VND", 25000000),
        ("500.000", 500000),
        ("120 000 000 VNĐ", 120000000),
        ("0 đ", 0),
        ("abc VNĐ", None),
        ("", None),
    ],
)
def test_vnd_amount_parsing(raw, expected):
    assert _parse_vnd_amount(raw) == expected


# ---------------------------------------------------------------------------
# 6. Administrative unit mismatch flagging (5 cases)
# ---------------------------------------------------------------------------

@pytest.mark.parametrize(
    "addr_a,addr_b,expect_flag",
    [
        ("Quận Bình Thạnh, TP. Hồ Chí Minh", "Quận Bình Thạnh, TP. Hồ Chí Minh", False),
        ("Quan Binh Thanh, TP. Ho Chi Minh", "Quận Bình Thạnh, TP. Hồ Chí Minh", False),
        ("Phường 1, Quận Bình Thạnh", "Phường Gia Định, TP. Hồ Chí Minh", True),
        ("Quận 2, TP. Hồ Chí Minh", "TP. Thủ Đức, TP. Hồ Chí Minh", True),
        ("Huyện Gia Lâm, Hà Nội", "Quận Gia Lâm, Hà Nội", True),
    ],
)
def test_admin_unit_mismatch_flag(addr_a, addr_b, expect_flag):
    res = _check_admin_unit_mismatch(addr_a, addr_b)
    assert res["flag_for_review"] is expect_flag


# ---------------------------------------------------------------------------
# 7. StatementContractChecker - statements (8 cases)
# ---------------------------------------------------------------------------

@pytest.mark.parametrize(
    "text,req_months,expected_status",
    [
        ("Sao kê tháng 08/2026, 09/2026, 10/2026", 3, "VALID"),
        ("Sao kê 08/2026 và 10/2026 và 11/2026", 3, "PERIOD_GAP"),
        ("Sao kê tháng 09/2026, 10/2026", 3, "PERIOD_GAP"),
        ("Sao kê tháng 09/2026, 10/2026", 2, "VALID"),
        ("Sao kê 11/2025, 12/2025, 01/2026", 3, "VALID"),
        ("Sao kê 10/2025, 12/2025, 01/2026", 3, "PERIOD_GAP"),
        ("Không có dữ liệu ngày tháng", 3, "PERIOD_GAP"),
        ("Sao kê 01/2026 - 02/2026 - 03/2026 - 04/2026", 4, "VALID"),
    ],
)
def test_statement_checker_periods(text, req_months, expected_status):
    checker = StatementContractChecker(default_required_months=3)
    res = checker.check_statement([{"pageAnchor": 1, "text": text}], required_months=req_months)
    assert res["status"] == expected_status


# ---------------------------------------------------------------------------
# 8. StatementContractChecker - contracts & signature hints (6 cases)
# ---------------------------------------------------------------------------

@pytest.mark.parametrize(
    "text,expected_status",
    [
        ("Đại diện bên vay ký, đóng dấu", "VALID"),
        ("Người làm đơn ký và ghi rõ họ tên", "VALID"),
        ("Giám đốc ky ten", "VALID"),
        ("Chu ky cua khach hang", "VALID"),
        ("Điều khoản thanh toán khoản vay tiêu dùng.", "MISSING_SIGNATURE"),
        ("Phụ lục biểu phí dịch vụ năm 2026.", "MISSING_SIGNATURE"),
    ],
)
def test_contract_checker_signature_hint(text, expected_status):
    checker = StatementContractChecker()
    res = checker.check_contract([{"pageAnchor": 5, "text": text}])
    assert res["status"] == expected_status
    assert res["signature_hint_only"] is True
    assert "cán bộ" in res["review_hint"].lower()


# ---------------------------------------------------------------------------
# 9. Integration / API safety tests: ENCRYPTED, BLURRY, dynamic statementMonths
# ---------------------------------------------------------------------------

def _build_encrypted_pdf_bytes() -> bytes:
    """Tạo PDF có mật khẩu nếu có PyMuPDF (fitz); skip nếu môi trường thiếu hỗ trợ."""
    if classifier_app.fitz is None:
        pytest.skip("PyMuPDF (fitz) is not installed")
    doc = classifier_app.fitz.open()
    page = doc.new_page()
    page.insert_text((72, 72), "Protected statement")
    buf = doc.tobytes(
        encryption=classifier_app.fitz.PDF_ENCRYPT_AES_256,
        owner_pw="owner-secret",
        user_pw="user-secret",
        permissions=classifier_app.fitz.PDF_PERM_ACCESSIBILITY,
    )
    doc.close()
    return buf


def test_safe_encrypted_pdf_no_500(tmp_path: Path):
    enc_pdf = tmp_path / "encrypted_statement.pdf"
    enc_pdf.write_bytes(_build_encrypted_pdf_bytes())

    req = AnalyzeRequest(
        applicationId="APP-ENC-01",
        dossierVersion=1,
        statementMonths=3,
        files=[
            FileData(
                fileId="f-enc",
                fileName="encrypted_statement.pdf",
                filePath=str(enc_pdf),
            )
        ],
    )
    resp = asyncio.run(analyze_dossier(req))
    assert resp.applicationId == "APP-ENC-01"
    assert resp.results[0].fileStatus == "ENCRYPTED"
    assert resp.results[0].error == "PDF_ENCRYPTED"


def test_monthly_headings_exclude_dates_from_bills():
    pages = [{"text": "KỲ SAO KÊ: THÁNG 07/2026\nĐiện tháng 06/2026"},
             {"text": "Kỳ sao kê: tháng 09/2026\nThanh toán hóa đơn điện nước tháng 08/2026"}]
    checker = StatementContractChecker()
    result = checker.check_statement(pages, required_months=3)
    assert result["status"] == "PERIOD_GAP"
    assert result["missing_months"] == ["08/2026"]
    assert result["found_months"] == ["07/2026", "09/2026"]
    assert checker.check_statement(pages + [pages[1]])["status"] == "PERIOD_GAP"
    assert checker.check_statement(pages + [{"text": "KỲ SAO KÊ: THÁNG 08/2026"}])["status"] == "VALID"


@pytest.mark.parametrize("months,missing", [
    (["09/2026", "10/2026"], "08/2026"),
    (["01/2027", "02/2027"], "12/2026"),
])
def test_first_statement_period_from_consistent_printed_pages(months, missing):
    pages = [{"text": f"KỲ SAO KÊ: THÁNG {m}\nHóa đơn tháng {missing}\nTrang {i}/3"}
             for i, m in enumerate(months, 2)]
    checker = StatementContractChecker()
    result = checker.check_statement(pages)
    assert result["status"] == "PERIOD_GAP"
    assert result["missing_months"] == [missing]
    assert result["found_months"] == months
    pages[1]["text"] = pages[1]["text"].replace("3/3", "2/3")
    assert missing not in checker.check_statement(pages)["missing_months"]


def test_safe_blurry_image_no_500(tmp_path: Path):
    blur_img_path = tmp_path / "blurry_cccd.png"
    flat_gray = np.full((600, 900, 3), 180, dtype=np.uint8)
    blurred = cv2.GaussianBlur(flat_gray, (31, 31), 0)
    assert cv2.imwrite(str(blur_img_path), blurred)

    req = AnalyzeRequest(
        applicationId="APP-BLUR-01",
        dossierVersion=1,
        statementMonths=3,
        files=[
            FileData(
                fileId="f-blur",
                fileName="blurry_cccd.png",
                filePath=str(blur_img_path),
            )
        ],
    )
    resp = asyncio.run(analyze_dossier(req))
    import hashlib
    result = resp.results[0]
    assert result.sha256 == hashlib.sha256(blur_img_path.read_bytes()).hexdigest()
    assert len(result.pages) == 1
    page = result.pages[0]
    assert page.documentClass == "UNKNOWN" and page.pageAnchor == 1
    assert page.needsReview and not page.ocrUsed and page.confidence == 0
    assert resp.results[0].fileStatus == "BLURRY"
    assert resp.results[0].error is None


def test_analyze_dossier_dynamic_statement_months(tmp_path: Path, monkeypatch):
    pdf_path = tmp_path / "statement_2m.pdf"
    pdf_path.write_bytes(b"%PDF-1.4\n%%EOF\n")

    monkeypatch.setattr(
        classifier_app,
        "inspect_input_file",
        lambda path, name=None: {"ok": True},
    )
    monkeypatch.setattr(
        classifier_app,
        "process_documents",
        lambda files: [
            {
                "sha256": "abc123",
                "pages": [
                    {
                        "pageAnchor": 1,
                        "documentClass": "BANK_STATEMENT",
                        "confidence": 0.95,
                        "matchedKeywords": ["sao kê"],
                        "ocrUsed": False,
                        "needsReview": False,
                        "text": "Sao kê tháng 08/2026, 09/2026",
                    }
                ],
            }
        ],
    )

    req_strict = AnalyzeRequest(
        applicationId="APP-STMT-3",
        dossierVersion=1,
        statementMonths=3,
        files=[FileData(fileId="f1", fileName="statement_2m.pdf", filePath=str(pdf_path))],
    )
    resp_strict = asyncio.run(analyze_dossier(req_strict))
    assert resp_strict.results[0].fileStatus == "PERIOD_GAP"

    req_relaxed = AnalyzeRequest(
        applicationId="APP-STMT-2",
        dossierVersion=1,
        statementMonths=2,
        files=[FileData(fileId="f1", fileName="statement_2m.pdf", filePath=str(pdf_path))],
    )
    resp_relaxed = asyncio.run(analyze_dossier(req_relaxed))
    assert resp_relaxed.results[0].fileStatus == "VALID"
