"""field_extractor.py - trich xuat toi da 15 truong trong yeu tu 1 trang da phan loai.

Moi truong tra ve 3 lop (RFP REV/INT-02), kem pageAnchor va confidence:
  raw_value        : chuoi goc AI doc duoc
  normalized_value : gia tri chuan hoa. NULL neu chuan hoa loi hoac do tin cay thap (khong doan bua)
  verified_value   : LUON None - chi can bo tham dinh moi dien
Truong khong tim thay van co mat (issue=not_found) de backend biet AI da thu doc.

Toi thieu hoa du lieu: chi doc dung 15 truong duoi day, KHONG doc lich su giao dich.
So CCCD / so tai khoan luon la STRING (giu so 0 dau). So tai khoan bi che chi con 4 so cuoi.
"""
import re

try:
    from .normalizers import (fold, clean_spaces, normalize_date, normalize_money,
                             normalize_id_number, normalize_account_number,
                             normalize_term_months, normalize_name, normalize_text)
except ImportError:  # chay truc tiep (python pipeline.py)
    from normalizers import (fold, clean_spaces, normalize_date, normalize_money,
                             normalize_id_number, normalize_account_number,
                             normalize_term_months, normalize_name, normalize_text)

LOW_CONF = 0.7
CONF_TEXT_LAYER, CONF_OCR = 0.95, 0.80
MAX_FIELDS = 15

SIGNATURE_PHRASES = ["ky, dong dau", "ky va ghi ro", "ky, ghi ro", "chu ky", "ky ten",
                     "nguoi vay ky", "dong dau"]
CONTRACT_TYPES = [  # thu tu quan trong: 'khong xac dinh thoi han' phai xet truoc 'xac dinh thoi han'
    ("INDEFINITE", ["khong xac dinh thoi han"]),
    ("FIXED_TERM", ["xac dinh thoi han", "co thoi han"]),
    ("PROBATION", ["thu viec"]),
]

# 15 truong: id_number, full_name, date_of_birth, date_of_expiry | employer_name, contract_type,
# monthly_salary, contract_end_date, signature_hint | account_number, period_from, period_to |
# loan_amount, loan_term_months, loan_purpose  (full_name & signature_hint dung chung nhieu loai)
FIELD_SPECS = {
    "NATIONAL_ID": [
        ("id_number", ["so dinh danh ca nhan", "so can cuoc", "so cccd", "so cmnd"], normalize_id_number, "id"),
        ("full_name", ["ho va ten", "ho ten", "full name"], normalize_name, "line"),
        ("date_of_birth", ["ngay sinh", "date of birth"], normalize_date, "date"),
        ("date_of_expiry", ["co gia tri den", "gia tri den", "ngay het han"], normalize_date, "date"),
    ],
    "LABOR_CONTRACT": [
        ("employer_name", ["nguoi su dung lao dong", "ben a"], normalize_text, "line"),
        ("full_name", ["nguoi lao dong", "ben b"], normalize_name, "line"),
        ("contract_type", None, None, "contract_type"),
        ("monthly_salary", ["muc luong", "luong co ban", "tien luong"], normalize_money, "money"),
        ("contract_end_date", ["den ngay", "ngay het han hop dong"], normalize_date, "date"),
        ("signature_hint", None, None, "signature"),
    ],
    "BANK_STATEMENT": [
        ("account_number", ["so tai khoan", "account number"], normalize_account_number, "account"),
        ("period_from", ["tu ngay", "sao ke tu"], normalize_date, "date"),
        ("period_to", ["den ngay"], normalize_date, "date"),
    ],
    "LOAN_APPLICATION": [
        ("full_name", ["ho va ten nguoi vay", "ho ten nguoi vay", "ho va ten", "ho ten"], normalize_name, "line"),
        ("loan_amount", ["so tien vay", "so tien de nghi vay"], normalize_money, "money"),
        ("loan_term_months", ["thoi han vay"], normalize_term_months, "term"),
        ("loan_purpose", ["muc dich vay", "muc dich su dung von"], normalize_text, "line"),
        ("signature_hint", None, None, "signature"),
    ],
}
assert len({s[0] for v in FIELD_SPECS.values() for s in v}) <= MAX_FIELDS

_VALUE_RE = {   # ap dung tren ban KHONG DAU, chu thuong (fold giu nguyen do dai)
    "id": r"(?=(?:\D*\d){5})[\doilsb|][\doilsb|\s]{7,16}[\doilsb|]",
    "account": r"[\d*x•][\d*x•\s.\-]{4,26}[\d*x•]",
    "date": r"(?:\d{1,2}\s*[/\-.]\s*\d{1,2}\s*[/\-.]\s*\d{4}|ngay\s*\d{1,2}\s*thang\s*\d{1,2}\s*nam\s*\d{4})",
    "money": r"\d[\d.,\s]*(?:\s*(?:nghin|ngan|trieu|ty|ti|tr)\b)?",
    "term": r"\d+\s*nam(?:\s*\d+\s*thang)?|\d+\s*thang",
}


def _garble_ratio(s: str) -> float:
    return sum(1 for c in s if not (c.isalnum() or c in " .,'-/")) / max(len(s), 1)


def _find_labeled(lines, folded, labels, kind):
    """Tra (raw, so_dong, nhan) cua lan khop dau tien, hoac None."""
    for label in labels:
        pat = re.compile(rf"(?<![a-z0-9]){re.escape(label)}\s*[:\-–]?")
        for i, fl in enumerate(folded):
            m = pat.search(fl)
            if not m:
                continue
            tail_orig, tail_fold = lines[i][m.end():], fl[m.end():]
            if not tail_fold.strip() and i + 1 < len(lines):        # gia tri o dong ke tiep
                tail_orig, tail_fold = lines[i + 1], folded[i + 1]
            if kind == "line":
                raw = tail_orig
            else:
                vm = re.search(_VALUE_RE[kind], tail_fold)
                if not vm or not vm.group(0).strip():
                    continue
                raw = tail_orig[vm.start():vm.end()]
            raw = clean_spaces(raw)
            if raw:
                return raw, i, label
    return None


def _find_phrase(lines, folded, phrases):
    for ph in phrases:
        for i, fl in enumerate(folded):
            j = fl.find(ph)
            if j >= 0:
                return clean_spaces(lines[i][j:j + len(ph)]), i
    return None


def _field(name, page, raw, norm, conf, issue=None, **extra):
    review = issue is not None or conf < LOW_CONF
    if review:
        norm = None                      # mo / do tin cay thap / chuan hoa loi -> null, khong doan
    d = {"field": name, "pageAnchor": page, "raw_value": raw, "normalized_value": norm,
         "verified_value": None, "confidence": round(conf, 3), "needsReview": review, "issue": issue}
    d.update(extra)
    return d


def extract_fields(text: str, document_class: str, page_no: int = 1, ocr_used: bool = False) -> list:
    specs = FIELD_SPECS.get(document_class)
    if not specs:
        return []
    base = CONF_OCR if ocr_used else CONF_TEXT_LAYER
    lines = [ln for ln in text.splitlines() if ln.strip()]
    folded = [fold(ln) for ln in lines]
    out = []
    for name, labels, normalizer, kind in specs:
        if kind == "signature":       # chi la GOI Y tu khoa, khong khang dinh co chu ky - can bo phai doi chieu
            hit = _find_phrase(lines, folded, SIGNATURE_PHRASES)
            if hit:
                out.append(_field(name, page_no, hit[0], "SIGNATURE_KEYWORD_PRESENT", base,
                                  "officer_must_verify", isHint=True, line=hit[1] + 1)
                           | {"needsReview": True})
            else:
                out.append(_field(name, page_no, None, None, 0.0, "not_found", isHint=True))
            continue
        if kind == "contract_type":
            hit = None
            for value, phrases in CONTRACT_TYPES:
                hit = _find_phrase(lines, folded, phrases)
                if hit:
                    out.append(_field(name, page_no, hit[0], value, base, line=hit[1] + 1))
                    break
            if not hit:
                out.append(_field(name, page_no, None, None, 0.0, "not_found"))
            continue
        found = _find_labeled(lines, folded, labels, kind)
        if not found:
            out.append(_field(name, page_no, None, None, 0.0, "not_found"))
            continue
        raw, line_no, label = found
        norm, err = normalizer(raw)
        conf = base
        if ocr_used and _garble_ratio(raw) > 0.2:
            conf = 0.4
        if name == "account_number":     # toi thieu hoa: khong luu so tai khoan day du trong raw_value
            raw = norm or "*" * max(len(raw) - 4, 0) + raw[-4:]
        out.append(_field(name, page_no, raw, norm, 0.0 if err else conf, err,
                          matchedLabel=label, line=line_no + 1))
    return out


def merge_document_fields(page_fields: list) -> list:
    """Gop truong nhieu trang cung 1 tai lieu: uu tien ban co normalized_value, confidence cao.
    2 trang cho 2 gia tri chuan hoa KHAC nhau -> issue='conflict' + needsReview."""
    best = {}
    for f in page_fields:
        cur = best.get(f["field"])
        if cur is None:
            best[f["field"]] = dict(f)
            continue
        if f["normalized_value"] is None:
            continue
        if cur["normalized_value"] is None:
            best[f["field"]] = dict(f)
        elif cur["normalized_value"] != f["normalized_value"]:
            if f["confidence"] > cur["confidence"]:
                best[f["field"]] = dict(f)
            best[f["field"]].update(issue="conflict", needsReview=True)
    return list(best.values())
