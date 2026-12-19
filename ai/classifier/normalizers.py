"""normalizers.py - chuan hoa gia tri trich xuat (raw_value -> normalized_value).

Moi ham nhan chuoi THO (raw_value) va tra ve (normalized_value, loi).
  - Thanh cong: (gia_tri, None)
  - That bai  : (None, "ma_loi")  -> truong se bi danh dau needsReview, KHONG doan bua.
"""
import re
import unicodedata
from datetime import date

_DATE_NUM = re.compile(r"(?<!\d)(\d{1,2})\s*[/\-.]\s*(\d{1,2})\s*[/\-.]\s*(\d{4})(?!\d)")
_DATE_TEXT = re.compile(r"ngay\s*(\d{1,2})\s*thang\s*(\d{1,2})\s*nam\s*(\d{4})")
_MONTH_YEAR = re.compile(r"(?<!\d)(\d{1,2})\s*[/\-]\s*(\d{4})(?!\d)")


def fold(text: str) -> str:
    """Bo dau, ha chu thuong, GIU NGUYEN do dai (1 ky tu -> 1 ky tu) de map nguoc ve ban goc."""
    text = unicodedata.normalize("NFC", text)
    out = []
    for ch in text:
        if ch in "đĐ":
            out.append("d")
            continue
        base = "".join(c for c in unicodedata.normalize("NFD", ch)
                       if unicodedata.category(c) != "Mn")
        out.append((base or ch)[:1].lower() if base else ch)
    return "".join(out)


def clean_spaces(text: str) -> str:
    return re.sub(r"\s+", " ", unicodedata.normalize("NFC", text)).strip()


def _mk_date(d, m, y):
    try:
        return date(int(y), int(m), int(d)).isoformat()
    except ValueError:
        return None


def normalize_date(raw: str):
    """'01/01/1995' | '1-1-1995' | 'ngay 5 thang 8 nam 2026' -> '1995-01-01'."""
    f = fold(raw)
    m = _DATE_NUM.search(f) or _DATE_TEXT.search(f)
    if not m:
        return None, "date_format_not_recognized"
    iso = _mk_date(*m.groups())
    return (iso, None) if iso else (None, "date_invalid")


def normalize_month_year(raw: str):
    """'07/2026' -> '2026-07'."""
    m = _MONTH_YEAR.search(raw)
    if not m or not 1 <= int(m.group(1)) <= 12:
        return None, "month_year_invalid"
    return f"{m.group(2)}-{int(m.group(1)):02d}", None


_UNITS = {"nghin": 10**3, "ngan": 10**3, "k": 10**3, "trieu": 10**6, "tr": 10**6,
          "ty": 10**9, "ti": 10**9}


def normalize_money(raw: str):
    """So tien VND -> int.  '20.000.000 dong' -> 20000000 ; '20 trieu' -> 20000000 ;
    '1,5 trieu' -> 1500000.  Chuoi mo ho (vd '1.5') -> loi, khong doan."""
    f = fold(raw)
    m = re.search(r"(\d[\d.,\s]*)\s*(nghin|ngan|trieu|ty|ti|tr|k)?\b", f)
    if not m:
        return None, "money_not_found"
    num, unit = m.group(1).strip(), m.group(2)
    num = re.sub(r"\s+", "", num).rstrip(".,")
    if unit:                                   # '1,5 trieu' : dau , hoac . la phan thap phan
        n = num.replace(",", ".")
        if n.count(".") > 1 or not re.fullmatch(r"\d+(\.\d+)?", n):
            return None, "money_ambiguous"
        return int(round(float(n) * _UNITS[unit])), None
    if re.fullmatch(r"\d+", num):
        return int(num), None
    if re.fullmatch(r"\d{1,3}([.,]\d{3})+", num):          # dau cham/phay ngan cach hang nghin
        return int(re.sub(r"[.,]", "", num)), None
    if re.fullmatch(r"\d{1,3}(\.\d{3})+,\d{1,2}", num):    # 1.000.000,50
        return int(num.split(",")[0].replace(".", "")), None
    return None, "money_ambiguous"


def normalize_id_number(raw: str):
    """CCCD 12 so, CMND 9 so. TRA VE CHUOI (giu so 0 dau). Co chu lan trong day so
    (vd '079O99OO1234' do OCR doc nham O<->0) -> KHONG tu sua, tra loi de can bo xac minh."""
    compact = re.sub(r"[\s.\-]", "", raw)
    if len(compact) not in (9, 12):
        return None, "id_number_bad_length"
    if not compact.isdigit():
        return None, "id_number_ocr_ambiguous"
    return compact, None


def normalize_account_number(raw: str):
    """So tai khoan: luon la CHUOI. Toi thieu hoa du lieu: chi giu 4 so cuoi, che phan con lai
    ('123456789' -> '*****6789'). So da che san ('****6789') duoc giu nguyen."""
    s = re.sub(r"[\s.\-]", "", raw).replace("X", "*").replace("x", "*").replace("•", "*")
    if not re.fullmatch(r"[\d*]{6,24}", s) or not re.search(r"\d{4}$", s):
        return None, "account_number_invalid"
    return "*" * (len(s) - 4) + s[-4:], None


def normalize_term_months(raw: str):
    """'36 thang' -> 36 ; '3 nam' -> 36 ; '1 nam 6 thang' -> 18."""
    f = fold(raw)
    years = re.search(r"(\d+)\s*nam", f)
    months = re.search(r"(\d+)\s*thang", f)
    if not years and not months:
        return None, "term_not_found"
    return (int(years.group(1)) * 12 if years else 0) + (int(months.group(1)) if months else 0), None


def normalize_gender(raw: str):
    f = fold(raw).strip()
    if f.startswith("nam"):
        return "MALE", None
    if f.startswith("nu"):
        return "FEMALE", None
    return None, "gender_unknown"


def normalize_name(raw: str):
    """Gop khoang trang, bo ky tu la, giu dau tieng Viet. Khong doan/sua chinh ta."""
    name = clean_spaces(re.sub(r"[^\w\s.'\-]", " ", raw, flags=re.UNICODE))
    if len(name) < 2 or re.search(r"\d", name):
        return None, "name_invalid"
    return name.upper(), None


def normalize_text(raw: str):
    t = clean_spaces(raw)
    return (t, None) if t else (None, "empty")
