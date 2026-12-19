"""dedupe.py - chong trung trang sao ke (RFP DOC-08).

Nguyen tac: KHONG xoa trang. Trang trung duoc gan duplicateOf + duplicateReason de:
  - khong bi dem 2 lan khi tinh du 3 thang sao ke
  - can bo van thay du trang goc va co the ghi de neu AI nhan sai.

3 tang phat hien (tang truoc nhanh/chac hon):
  1. EXACT  : van ban sau chuan hoa giong het (hash)
  2. FUZZY  : giong >= 0.92 theo shingle 5 tu (scan lai / OCR lech vai ky tu)
  3. ROWS   : cung tap dong giao dich (ngay + so tien), >= 2 dong, giong >= 0.9
              va khong khac so tai khoan
"""
import hashlib
import re

try:
    from .normalizers import fold
except ImportError:  # chay truc tiep (python pipeline.py)
    from normalizers import fold

FUZZY_THRESHOLD = 0.92
ROWS_THRESHOLD = 0.90
MIN_ROWS = 2

_DATE = re.compile(r"(?<!\d)(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4})(?!\d)")
_AMOUNT = re.compile(r"(?<![\d/.\-])\d{1,3}(?:[.,]\d{3})+(?![\d/])|(?<![\d/.\-])\d{5,}(?![\d/])")
_MONTH_LABEL = re.compile(r"thang\s*(\d{1,2})\s*[/\-]\s*(\d{4})")
_ACCOUNT = re.compile(r"so\s*tai\s*khoan\s*[:\-]?\s*([\d][\d\s.\-]{4,22}\d)")


def norm_tokens(text: str) -> list:
    return re.sub(r"[^a-z0-9]+", " ", fold(text)).split()


def page_hash(text: str) -> str:
    """Ma bam noi dung trang (sau chuan hoa bo dau/dau cau/khoang trang) - dung so sanh trang trung."""
    return hashlib.sha256(" ".join(norm_tokens(text)).encode()).hexdigest()


def _shingles(tokens, k=5):
    if len(tokens) < k:
        return {" ".join(tokens)} if tokens else set()
    return {" ".join(tokens[i:i + k]) for i in range(len(tokens) - k + 1)}


def jaccard(a: set, b: set) -> float:
    if not a and not b:
        return 1.0
    return len(a & b) / len(a | b) if (a | b) else 0.0


def transaction_rows(text: str) -> set:
    """Moi dong co ngay + >= 1 so tien -> khoa 'yyyy-mm-dd|amount1|amount2'."""
    rows = set()
    for line in text.splitlines():
        d = _DATE.search(line)
        if not d:
            continue
        amounts = [re.sub(r"[.,]", "", a) for a in _AMOUNT.findall(line[d.end():])]
        if amounts:
            rows.add(f"{int(d.group(3)):04d}-{int(d.group(2)):02d}-{int(d.group(1)):02d}|" + "|".join(amounts))
    return rows


def account_number(text: str):
    m = _ACCOUNT.search(fold(text))
    return re.sub(r"\D", "", m.group(1)) if m else None


def statement_months(text: str) -> set:
    """Cac thang (YYYY-MM) xuat hien trong ngay giao dich / nhan 'thang MM/YYYY' cua trang."""
    months = {f"{int(y):04d}-{int(m):02d}" for _, m, y in _DATE.findall(text) if 1 <= int(m) <= 12}
    for m, y in _MONTH_LABEL.findall(fold(text)):          # 'luong thang 07/2026'
        if 1 <= int(m) <= 12:
            months.add(f"{int(y):04d}-{int(m):02d}")
    return months


def find_duplicates(pages: list) -> dict:
    """pages: list dict {file, page, documentClass, text}. Chi xet BANK_STATEMENT.
    Tra ve {(file, page): {"duplicateOf": (file, page), "reason": ..., "similarity": ...}}."""
    seen, dups = [], {}
    for p in pages:
        if p.get("documentClass") != "BANK_STATEMENT":
            continue
        toks = norm_tokens(p["text"])
        if not toks:
            continue
        rec = {"key": (p["file"], p["page"]),
               "hash": page_hash(p["text"]),
               "sh": _shingles(toks), "rows": transaction_rows(p["text"]),
               "acct": account_number(p["text"])}
        hit = None
        for s in seen:
            if rec["hash"] == s["hash"]:
                hit = (s["key"], "EXACT", 1.0)
            else:
                sim = jaccard(rec["sh"], s["sh"])
                if sim >= FUZZY_THRESHOLD:
                    hit = (s["key"], "FUZZY", round(sim, 3))
                elif (len(rec["rows"]) >= MIN_ROWS and len(s["rows"]) >= MIN_ROWS
                      and not (rec["acct"] and s["acct"] and rec["acct"] != s["acct"])):
                    rs = jaccard(rec["rows"], s["rows"])
                    if rs >= ROWS_THRESHOLD:
                        hit = (s["key"], "ROWS", round(rs, 3))
            if hit:
                break
        if hit:
            dups[rec["key"]] = {"duplicateOf": hit[0], "reason": hit[1], "similarity": hit[2]}
        else:
            seen.append(rec)
    return dups
