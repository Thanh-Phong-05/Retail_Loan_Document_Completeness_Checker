import sys
from pathlib import Path
import numpy as np
import pytest

ROOT_DIR = Path(__file__).resolve().parents[3]
if str(ROOT_DIR) not in sys.path:
    sys.path.insert(0, str(ROOT_DIR))

from ai.extractor import id_card_checker as checker  # đổi tên import nếu file của bạn là id_card_checker.py


def test_mask_pii_redacts_sensitive_fields():
    msg = "CCCD 079204001234 DOB 15/08/1995 MRZ IDVNM12345678901234567890 NGUYEN<<VAN<A"
    masked = checker.mask_pii(msg)
    assert "079204001234" not in masked
    assert "15/08/1995" not in masked
    assert "[REDACTED_MRZ_NAME]" in masked


@pytest.mark.parametrize(
    "raw,expected",
    [
        ("29/02/2024", "29/02/2024"),
        ("30/02/2024", None),
        ("15/13/2026", None),
        ("O1/O8/1995", "01/08/1995"),
    ],
)
def test_validate_and_normalize_date(raw, expected):
    assert checker._validate_and_normalize_date(raw) == expected


@pytest.mark.parametrize(
    "raw,expected",
    [
        ("079204001234", "079204001234"),
        ("000204001234", None),
        ("123456789", None),
    ],
)
def test_validate_id_number(raw, expected):
    assert checker._validate_id_number(raw) == expected


def test_reject_fixed_label_as_value():
    assert checker._validate_full_name("Họ và tên / Full name") is None
    assert checker._validate_free_text_value("Nơi thường trú / Place of residence") is None
    assert checker._validate_gender("Giới tính / Sex") is None


def test_mrz_checksum_valid_and_invalid():
    valid_mrz = (
        "IDVNM2000123457001200012345<<8\n"
        "0001018M3001019VNM<<<<<<<<<<<8\n"
        "NGUYEN<<VAN<A<<<<<<<<<<<<<<<<<"
    )
    parsed = checker.parse_and_validate_mrz(valid_mrz)
    assert parsed["mrz"]["valid_format"] is True
    assert parsed["mrz"]["checksum_valid"] is True

    bad_mrz = valid_mrz.replace("0001018M", "0001019M", 1)
    parsed_bad = checker.parse_and_validate_mrz(bad_mrz)
    assert parsed_bad["mrz"]["checksum_valid"] is False


def test_verify_front_back_mismatch():
    front = {"id_number": "079204001234", "full_name": "NGUYEN VAN A", "date_of_birth": "01/01/1995"}
    back = {"_mrz_cross_check": {"id_number": "079204009999", "full_name_ascii": "NGUYEN VAN A", "dob_yymmdd": "950101"}}
    same, warnings = checker._verify_front_back_same_person(front, back)
    assert same is False
    assert warnings


def test_merge_ocr_vietocr_unavailable_keeps_tesseract_conf():
    tess = {
        "available": True,
        "raw_text": "NGUYEN VAN A",
        "mrz_raw_text": "",
        "lines": [
            checker.OCRLineItem(
                text="NGUYEN VAN A",
                bbox=[10, 10, 200, 40],
                confidence=0.81,
                engine="tesseract",
                confidence_method="tesseract_word_mean_prob",
            )
        ],
    }
    viet = {"available": False, "raw_text": "", "lines": []}
    merged = checker.merge_ocr_results(tess, viet)
    assert merged["lines"][0]["confidence"] == 0.81
    assert merged["lines"][0]["selected_engine"] == "tesseract"


def test_to_json_safe_handles_nan_and_numpy():
    payload = {"score": np.float64(float("nan")), "cnt": np.int64(3)}
    safe = checker._to_json_safe(payload)
    assert safe == {"score": 0.0, "cnt": 3}


def test_process_from_classifier_result_no_id_page():
    res = checker.process_from_classifier_result(
        "dummy.pdf",
        {"pages": [{"pageAnchor": 1, "documentClass": "BANK_STATEMENT"}]},
    )
    assert res["status"] == "UNKNOWN_DOCUMENT"
    assert res["success"] is False


def test_vietocr_cluster_words_static_method():
    words = [
        {"text": "A", "bbox": [10, 10, 30, 30]},
        {"text": "B", "bbox": [35, 10, 60, 30]},
    ]
    segs = checker.VietOCREngine._cluster_words_into_segments(words)
    assert len(segs) == 1


def test_process_both_engines_unavailable_monkeypatch(monkeypatch):
    inst = checker.VietnamIDCardChecker.__new__(checker.VietnamIDCardChecker)
    inst.engine_config = checker.EngineConfig(enable_vietocr=False)
    inst.quality_config = checker.QualityConfig()
    inst.tesseract = type("T", (), {"available": False, "init_error": "down"})()
    inst.vietocr = type("V", (), {"available": False, "init_error": "off"})()
    out = inst.process([np.zeros((100, 100, 3), dtype=np.uint8)])
    assert out["status"] == "UNREADABLE"
    assert out["success"] is False

