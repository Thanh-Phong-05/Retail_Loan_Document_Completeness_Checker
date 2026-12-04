import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).parent.parent))
import pytest
from classifier import classify_text, load_config, normalize, classify_file

CFG = load_config()


def test_normalize_vietnamese():
    assert normalize("CĂN CƯỚC CÔNG DÂN") == "can cuoc cong dan"


@pytest.mark.parametrize("text,expected", [
    ("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM Căn cước công dân Số định danh cá nhân 012345678901 Ngày sinh", "NATIONAL_ID"),
    ("CAN CU0C C0NG DAN SO DINH DANH CA NHAN NOI THU0NG TRU", "NATIONAL_ID"),
    ("HỢP ĐỒNG LAO ĐỘNG Người sử dụng lao động Người lao động Mức lương 20.000.000", "LABOR_CONTRACT"),
    ("H0P D0NG LAO D0NG NGU0I SU DUNG LAO D0NG MUC LU0NG", "LABOR_CONTRACT"),
    ("SAO KÊ TÀI KHOẢN Số dư đầu kỳ Số dư cuối kỳ Ghi có lương tháng 08/2026", "BANK_STATEMENT"),
    ("SA0 KE TAI KHOAN S0 DU DAU KY GHI C0 LUONG THANG 08/2026", "BANK_STATEMENT"),
    ("ĐƠN ĐỀ NGHỊ VAY VỐN Số tiền vay 100.000.000 Mục đích vay tiêu dùng Người vay ký tên", "LOAN_APPLICATION"),
    ("D0N DE NGHI VAY V0N S0 TIEN VAY MUC DICH VAY NGU0I VAY", "LOAN_APPLICATION"),
])
def test_four_classes(text, expected):
    assert classify_text(text, CFG)["documentClass"] == expected


def test_normalize_preserves_numeric_tokens():
    assert normalize("CCCD 079099001234") == "cccd 079099001234"


@pytest.mark.parametrize(
    "text",
    ["Căn cước", "Sao kê", "Hợp đồng lao động", "Đơn đề nghị vay vốn"],
)
def test_single_strong_keyword_is_not_enough_evidence(text):
    assert classify_text(text, CFG)["documentClass"] == "UNKNOWN"


def test_competing_document_evidence_stays_unknown():
    result = classify_text(
        "CCCD ngày sinh số tài khoản ngày giao dịch",
        CFG,
    )

    assert result["scores"]["NATIONAL_ID"] == 4
    assert result["scores"]["BANK_STATEMENT"] == 2
    assert result["documentClass"] == "UNKNOWN"


def test_unrelated_page_is_unknown():
    assert classify_text("Thực đơn nhà hàng phở bò", CFG)["documentClass"] == "UNKNOWN"


def test_ambiguous_transaction_text_is_not_misclassified_as_statement():
    assert classify_text(
        "Giao dịch chuyển tiền và số dư cuối ngày",
        CFG,
    )["documentClass"] == "UNKNOWN"


def test_empty_page_is_unknown():
    assert classify_text("", CFG)["documentClass"] == "UNKNOWN"


def test_broken_file_is_reported_not_dropped(tmp_path):
    bad = tmp_path / "hong.pdf"
    bad.write_bytes(b"not a pdf")
    r = classify_file(bad, CFG)
    assert r["error"] is not None and r["pages"] == []
