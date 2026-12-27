from field_extractor import extract_fields, merge_document_fields


def fields(text, kind, page=1):
    return {x["field"]: x for x in extract_fields(text, kind, page)}


def test_bilingual_id_rejects_labels_and_uncertain_expiry():
    card = fields("s6/no: 012345678901\nHọ và tên / Full name:\nTrần An\n"
                  "Có giá trị đến / Date of expiry: ??\nĐịa chỉ: A\n01/01/2040", "NATIONAL_ID")
    assert card["id_number"]["normalized_value"] == "012345678901"
    assert card["full_name"]["normalized_value"] == "TRẦN AN"
    assert card["date_of_expiry"]["normalized_value"] is None
    assert all(x["verified_value"] is None for x in card.values())
    assert fields("Họ và tên / Full name:\nNgày sinh: 01/01/1990", "NATIONAL_ID")["full_name"]["normalized_value"] is None


def test_contract_heading_is_not_a_name():
    contract = fields("Người sử dụng lao động (Bên A):\n• Tên doanh nghiệp: Công ty X (Mã số thuế: 123)\n"
                      "Người lao động (Bên B):\n• Họ và tên: Lê An   Giới tính: Nam", "LABOR_CONTRACT")
    assert contract["employer_name"]["raw_value"] == "Công ty X"
    assert contract["full_name"]["raw_value"] == "Lê An"
    assert fields("Người lao động được tham gia BHXH", "LABOR_CONTRACT")["full_name"]["raw_value"] is None
    assert fields("Người lao động (Bên B):", "LABOR_CONTRACT")["full_name"]["raw_value"] is None


def test_applicant_labels_and_signature_on_page_two():
    app = fields("Họ và tên khách hàng: Trần An\nThời hạn đề nghị vay: 36 tháng\n"
                 "Mục đích sử dụng vốn vay: Mua xe", "LOAN_APPLICATION")
    assert app["full_name"]["normalized_value"] == "TRẦN AN"
    assert app["loan_term_months"]["normalized_value"] == 36
    assert app["loan_purpose"]["raw_value"] == "Mua xe"
    page2 = fields("(Ký và ghi rõ họ tên)", "LOAN_APPLICATION", 2)
    hint = merge_document_fields([app["signature_hint"], page2["signature_hint"]])[0]
    assert hint["pageAnchor"] == 2 and hint["needsReview"]
    assert hint["normalized_value"] is None and hint["verified_value"] is None


def test_statement_bounds_require_contiguous_explicit_ranges():
    first = extract_fields("Kỳ sao kê: Tháng 12/2026 (01/12/2026 - 31/12/2026)", "BANK_STATEMENT", 1)
    second = extract_fields("Kỳ sao kê: Tháng 01/2027 (01/01/2027 - 31/01/2027)", "BANK_STATEMENT", 2)
    last = extract_fields("Kỳ sao kê: Tháng 02/2027 (01/02/2027 - 28/02/2027)", "BANK_STATEMENT", 3)
    result = {f["field"]: f for f in merge_document_fields(second + first + last)}
    assert result["period_from"]["normalized_value"] == "2026-12-01"
    assert result["period_to"]["normalized_value"] == "2027-02-28"
    assert result["period_to"]["pageAnchor"] == 3
    for f in merge_document_fields(first + last):
        if f["field"].startswith("period_"):
            assert f["normalized_value"] is None and f["needsReview"]
    assert fields("01/12/2026 - 31/12/2026", "BANK_STATEMENT")["period_from"]["normalized_value"] is None
