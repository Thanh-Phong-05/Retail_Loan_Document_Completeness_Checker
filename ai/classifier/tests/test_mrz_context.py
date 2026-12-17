import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from extractor.id_card_checker import (
    _bbox_touches_card_edge,
    _expand_quad_at_largest_corner,
    _extract_best_labeled_line_value,
    _has_substantial_label_overlap,
    _generate_mrz_evidence_candidates,
    _repair_mrz_line_context,
    _select_mrz_candidate,
    _strip_card_warp_margin,
    _validate_free_text_value,
    _validate_full_name,
    _validate_gender,
    OCRLineItem,
    CardSide,
    DocumentType,
    TesseractEngine,
    VietnamIDCardChecker,
    extract_fields_for_side,
    parse_and_validate_mrz,
)


def test_gender_uses_value_after_label_not_nationality_text():
    merged_row = (
        "gioi tinh / sex: nu quoc tich / nationality: viet nam"
    )

    assert _validate_gender(merged_row) == "Nữ"
    assert _validate_gender("viet nam") is None
    assert _validate_gender("nu") == "Nữ"
    assert _validate_gender("nam") == "Nam"


def test_gender_fallback_uses_only_lines_with_the_gender_label():
    labelled_line = OCRLineItem(
        text="Gioi tinh / Sex: Nu",
        bbox=[100, 200, 320, 230],
        confidence=0.82,
        engine="tesseract",
        confidence_method="tesseract_word_mean_prob",
    )
    nationality_line = OCRLineItem(
        text="Quoc tich: Viet Nam",
        bbox=[330, 200, 520, 230],
        confidence=0.91,
        engine="tesseract",
        confidence_method="tesseract_word_mean_prob",
    )
    engine = object.__new__(TesseractEngine)
    engine.available = True
    engine._recognize_lines = lambda image, psm: [labelled_line, nationality_line]

    assert engine.recognize_gender_fallback(object()) == [labelled_line]


def test_fixed_card_labels_are_not_extracted_as_field_values():
    labels = (
        "so / no",
        "ho va ten / full name",
        "ngay sinh / date of birth",
        "gioi tinh / sex",
        "que quan / place of origin",
        "noi thuong tru / place of residence",
        "co gia tri den / date of expiry",
        "dac diem nhan dang / personal identification",
        "ngay thang nam / date month year",
    )

    for label in labels:
        assert _validate_full_name(label) is None
        assert _validate_free_text_value(label) is None


def test_label_contaminated_address_is_rejected():
    assert _validate_free_text_value("Place orre. Phu Yen") is None
    assert _validate_free_text_value("Hoa Phong Tay Hoa Phu Yen") is not None


def test_permanent_residence_with_crop_edge_bbox_is_not_emitted():
    text = "Noi thuong tru: Hoa Phong Tay Hoa Phu Yen"
    edge_line = {
        "text": text,
        "bbox": [0, 726, 872, 807],
        "confidence": 0.8,
    }
    interior_line = {
        "text": text,
        "bbox": [80, 726, 872, 790],
        "confidence": 0.8,
    }
    args = {
        "doc_type": DocumentType.CITIZEN_ID_CARD,
        "side": CardSide.FRONT,
        "page_index": 0,
        "card_shape": (807, 1280),
    }

    assert _bbox_touches_card_edge(edge_line["bbox"], args["card_shape"])
    assert not _bbox_touches_card_edge(interior_line["bbox"], args["card_shape"])
    edge_result = extract_fields_for_side(
        merged_ocr={"merged_text": text, "lines": [edge_line]},
        **args,
    )
    interior_result = extract_fields_for_side(
        merged_ocr={"merged_text": text, "lines": [interior_line]},
        **args,
    )

    assert "permanent_residence" not in edge_result["fields"]
    assert "permanent_residence" in interior_result["fields"]


def test_card_quad_expands_only_the_corner_that_restores_the_most_area():
    quad = [
        [560.0, 751.0],
        [1698.0, 1391.0],
        [1454.0, 2088.0],
        [151.0, 1456.0],
    ]
    outer_quad = [
        [560.0, 707.0],
        [1827.0, 1461.0],
        [1384.0, 2205.0],
        [117.0, 1452.0],
    ]

    expanded = _expand_quad_at_largest_corner(
        np.array(quad, dtype="float32"),
        np.array(outer_quad, dtype="float32"),
    )

    assert expanded[2].tolist() == outer_quad[2]
    assert expanded[0].tolist() == quad[0]
    assert expanded[1].tolist() == quad[1]
    assert expanded[3].tolist() == quad[3]


def test_stripping_visual_crop_margin_restores_original_ocr_image():
    crop = np.arange(20 * 40 * 3, dtype=np.uint8).reshape((20, 40, 3))
    margin_x = max(1, round(crop.shape[1] * 0.015))
    margin_y = max(1, round(crop.shape[0] * 0.015))
    padded = np.pad(
        crop,
        ((margin_y, margin_y), (margin_x, margin_x), (0, 0)),
        mode="constant",
    )

    assert np.array_equal(_strip_card_warp_margin(padded), crop)


def test_labeled_line_selection_uses_one_high_confidence_overlapping_candidate():
    label = {
        "text": "Ho va ten / Full name",
        "bbox": [80, 200, 300, 220],
        "confidence": 0.9,
    }
    exact_value = {
        "text": "NGO TRUONG TIN",
        "bbox": [90, 224, 600, 250],
        "confidence": 0.82,
    }
    overlapping_noise = {
        "text": "NGO TRUONG TIN NGUYEN",
        "bbox": [90, 224, 600, 250],
        "confidence": 0.48,
    }

    result = _extract_best_labeled_line_value(
        [label, exact_value, overlapping_noise],
        ["ho va ten", "full name"],
        ["ngay sinh", "date of birth"],
        _validate_full_name,
    )

    assert result == ("NGO TRUONG TIN", exact_value["bbox"], 0.82)


def test_label_only_bilingual_line_is_not_selected_as_the_name():
    label = {
        "text": "Ho va ten I Full name",
        "bbox": [80, 200, 400, 225],
        "confidence": 0.94,
    }
    value = {
        "text": "Nguyen Van A",
        "bbox": [90, 229, 500, 255],
        "confidence": 0.72,
    }

    result = _extract_best_labeled_line_value(
        [label, value],
        ["ho va ten", "full name"],
        ["ngay sinh", "date of birth"],
        _validate_full_name,
    )

    assert result == ("NGUYEN VAN A", value["bbox"], 0.72)


def test_origin_candidate_overlapping_next_field_label_is_recovered_by_sparse_ocr():
    origin_label = {
        "text": "Que quan / Place of origin",
        "bbox": [350, 606, 900, 650],
        "confidence": 0.8,
    }
    contaminated_origin = {
        "text": "Alpha Commune Beta District Gamma Province Extra",
        "bbox": [353, 648, 1221, 742],
        "confidence": 0.9,
    }
    residence_label = {
        "text": "Noi thuong tru / Place of residence",
        "bbox": [348, 698, 1212, 753],
        "confidence": 0.9,
    }
    sparse_origin = OCRLineItem(
        text="Alpha Commune Beta District Gamma Province",
        bbox=[353, 648, 891, 700],
        confidence=0.95,
        engine="tesseract",
        confidence_method="tesseract_word_mean_prob",
    )
    merged_ocr = {
        "merged_text": (
            "Que quan / Place of origin Alpha Commune Beta District "
            "Gamma Province Extra Noi thuong tru / Place of residence"
        ),
        "lines": [origin_label, contaminated_origin, residence_label],
    }
    checker = object.__new__(VietnamIDCardChecker)
    checker.tesseract = type(
        "SparseOCRStub",
        (),
        {"recognize_sparse_layout": lambda self, image: [sparse_origin]},
    )()

    assert _has_substantial_label_overlap(
        contaminated_origin["bbox"],
        merged_ocr["lines"],
        ["que quan", "place of origin"],
        [
            "que quan",
            "place of origin",
            "noi thuong tru",
            "place of residence",
        ],
    )
    extraction_ocr = checker._add_sparse_origin_candidates(
        merged_ocr,
        {"color_sharp": np.zeros((1, 1, 3), dtype=np.uint8)},
        DocumentType.CITIZEN_ID_CARD,
        CardSide.FRONT,
    )
    result = extract_fields_for_side(
        merged_ocr=extraction_ocr,
        doc_type=DocumentType.CITIZEN_ID_CARD,
        side=CardSide.FRONT,
        page_index=0,
        card_shape=(807, 1280),
    )

    assert extraction_ocr is not merged_ocr
    assert len(extraction_ocr["lines"]) == len(merged_ocr["lines"]) + 1
    assert result["fields"]["place_of_origin"] == _validate_free_text_value(
        sparse_origin.text
    )


def test_contaminated_origin_is_not_restored_from_regex_or_spatial_fallback():
    lines = [
        {
            "text": "Que quan / Place of origin",
            "bbox": [350, 606, 900, 650],
            "confidence": 0.8,
        },
        {
            "text": "Alpha Commune Beta District Gamma Province Extra",
            "bbox": [353, 648, 1221, 742],
            "confidence": 0.9,
        },
        {
            "text": "Noi thuong tru / Place of residence",
            "bbox": [348, 698, 1212, 753],
            "confidence": 0.9,
        },
    ]

    result = extract_fields_for_side(
        merged_ocr={
            "merged_text": (
                "Que quan / Place of origin Alpha Commune Beta District "
                "Gamma Province Extra Noi thuong tru / Place of residence"
            ),
            "lines": lines,
        },
        doc_type=DocumentType.CITIZEN_ID_CARD,
        side=CardSide.FRONT,
        page_index=0,
        card_shape=(807, 1280),
    )

    assert "place_of_origin" not in result["fields"]


def test_front_name_extraction_does_not_concatenate_overlapping_ocr_lines():
    lines = [
        {
            "text": "Ho va ten / Full name",
            "bbox": [80, 200, 300, 220],
            "confidence": 0.9,
        },
        {
            "text": "NGO TRUONG TIN",
            "bbox": [90, 224, 600, 250],
            "confidence": 0.82,
        },
        {
            "text": "NGO TRUONG TIN NGUYEN",
            "bbox": [90, 224, 600, 250],
            "confidence": 0.48,
        },
    ]

    result = extract_fields_for_side(
        merged_ocr={
            "merged_text": "Ho va ten / Full name NGO TRUONG TIN NGUYEN",
            "lines": lines,
        },
        doc_type=DocumentType.CITIZEN_ID_CARD,
        side=CardSide.FRONT,
        page_index=0,
        card_shape=(807, 1280),
    )

    assert result["fields"]["full_name"] == "NGO TRUONG TIN"


def test_mrz_uses_exact_line3_candidate_instead_of_overlong_ocr():
    line1 = "IDVNM2000123457001200012345<<8"
    line2 = "0001018M3001019VNM<<<<<<<<<<<8"
    exact_line3 = "NGUYEN<<VAN<A" + "<" * 17
    overlong_line3 = exact_line3[:13] + "S" + exact_line3[14:] + "<<<"
    bad_candidate = f"{line1}\n{line2}\n{overlong_line3}"
    good_candidate = f"{line1}\n{line2}\n{exact_line3}"

    assert len(exact_line3) == 30
    assert len(overlong_line3) == 33
    assert _select_mrz_candidate(bad_candidate, good_candidate) == good_candidate


def test_mrz_line3_preserves_real_s():
    line = "NGOSS<<TRUONG<TIN<<<<<<<<<<<<<<"
    repaired = _repair_mrz_line_context(line, 2)

    assert "S" in repaired
    assert repaired.startswith("NGOSS<<")


def test_mrz_angle_bracket_candidates_do_not_replace_every_s():
    line = "NGOSS<<SOMETHING<<<<<<<<<<<<"
    candidates = _generate_mrz_evidence_candidates(line)

    assert line in candidates
    assert len(candidates) == 1
    assert all(candidate.count("S") >= line.count("S") for candidate in candidates)


def test_mrz_parser_does_not_turn_real_s_into_angle_bracket():
    line1 = "IDVNM2050073731095205007373<<3"
    line2 = "0505103M3005109VNM<<<<<<<<<<<4"
    line3 = "NGOSS<<TRUONG<SIN" + "<" * 13

    result = parse_and_validate_mrz(f"{line1}\n{line2}\n{line3}")
    mrz = result["mrz"]

    assert mrz["raw"] is not None
    assert "NGOSS" in mrz["raw"] or "NGOSS" in mrz["normalized"]


def test_missing_separator_candidate_is_available_but_not_applied_by_default():
    line = "NGOSSSTRUONGSIN<<<<<<<<<<<<<<"
    candidates = _generate_mrz_evidence_candidates(line)

    assert line in candidates
    assert any(candidate != line and "<<" in candidate for candidate in candidates)


def test_real_s_remains_in_line3():
    line = "NGOSS<<TRUONG<SIN<<<<<<<<<<<<<<"
    repaired = _repair_mrz_line_context(line, 2)

    assert "NGOSS" in repaired
