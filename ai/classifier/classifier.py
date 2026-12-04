"""classifier.py - UNIT02-39 (SUB-106.2)
Phan loai TUNG TRANG cua file PDF/JPG/PNG thanh:
NATIONAL_ID | LABOR_CONTRACT | BANK_STATEMENT | LOAN_APPLICATION | UNKNOWN

Cach dung:
  python classifier.py <file_hoac_thu_muc> [--out result.json]
"""
import argparse
import hashlib
import json
import os
import re
import sys
import unicodedata
from pathlib import Path
from typing import Sequence

CONFIG_PATH = Path(__file__).parent / "config" / "keywords.json"
SUPPORTED = {".pdf", ".jpg", ".jpeg", ".png"}
MIN_TEXT_CHARS = 120  # OCR short PDF text layers instead of trusting partial extraction
STRONG_W, WEAK_W = 3, 1
UNKNOWN = "UNKNOWN"


def normalize(text: str) -> str:
    """Normalize Vietnamese text and common OCR character confusions."""
    text = text.replace("đ", "d").replace("Đ", "D")
    text = unicodedata.normalize("NFD", text)
    text = "".join(c for c in text if unicodedata.category(c) != "Mn")
    text = re.sub(r"[^a-z0-9\s]", " ", text.lower())
    tokens = re.sub(r"\s+", " ", text).strip().split()
    confusables = str.maketrans({"0": "o", "1": "i", "5": "s"})
    normalized_tokens = []
    for token in tokens:
        has_letters = any(char.isalpha() for char in token)
        has_digits = any(char.isdigit() for char in token)
        if has_letters and has_digits:
            token = token.translate(confusables)
        normalized_tokens.append(token)
    return " ".join(normalized_tokens)


def load_config(path=CONFIG_PATH) -> dict:
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def _is_referenced_attachment(
    text: str, keyword: str, match: re.Match[str]
) -> bool:
    if keyword != "sao ke":
        return False

    marker = "dinh kem"
    marker_start = text.rfind(marker, 0, match.start())
    if marker_start < 0:
        return False

    words_after_marker = text[marker_start + len(marker):match.start()].split()
    return len(words_after_marker) <= 12


def classify_text(text: str, cfg: dict) -> dict:
    """Tra ve nhan, do tin cay, tu khoa khop. Khong du bang chung -> UNKNOWN."""
    norm = normalize(text)
    scores, matched = {}, {}
    for cls, kw in cfg["classes"].items():
        candidates = []
        seen_keywords = set()
        for words, weight in ((kw["strong"], STRONG_W), (kw["weak"], WEAK_W)):
            for w in words:
                normalized_keyword = normalize(w)
                if not normalized_keyword or normalized_keyword in seen_keywords:
                    continue
                seen_keywords.add(normalized_keyword)
                matches = list(
                    re.finditer(rf"\b{re.escape(normalized_keyword)}\b", norm)
                )
                if matches:
                    candidates.append(
                        (weight, len(normalized_keyword), w, matches)
                    )

        candidates.sort(key=lambda item: (-item[0], -item[1]))
        hits, score, matched_spans = [], 0, []
        for weight, _, keyword, matches in candidates:
            match = next(
                (
                    candidate
                    for candidate in matches
                    if not _is_referenced_attachment(
                        norm, normalize(keyword), candidate
                    )
                    and all(
                        candidate.end() <= start or candidate.start() >= end
                        for start, end in matched_spans
                    )
                ),
                None,
            )
            if match:
                hits.append(keyword)
                score += weight
                matched_spans.append((match.start(), match.end()))
        scores[cls], matched[cls] = score, hits
    ranked = sorted(scores.items(), key=lambda x: x[1], reverse=True)
    (best, top), (_, second) = ranked[0], ranked[1]
    if top < cfg["min_score"] or (top - second) < cfg["min_margin"]:
        return {"documentClass": UNKNOWN, "confidence": 0.0,
                "matchedKeywords": matched[best] if top else [],
                "scores": scores}
    confidence = round((top / (top + second + 1)) * min(1.0, top / 8), 3)
    return {"documentClass": best, "confidence": confidence,
            "matchedKeywords": matched[best], "scores": scores}


# ---------- doc noi dung tung trang ----------
def _ocr_image(pil_image) -> str:
    import pytesseract
    cmd = os.environ.get("TESSERACT_CMD",
                         r"C:\Program Files\Tesseract-OCR\tesseract.exe")
    if os.path.exists(cmd):
        pytesseract.pytesseract.tesseract_cmd = cmd
    try:
        return pytesseract.image_to_string(pil_image, lang="vie+eng")
    except pytesseract.TesseractError:  # chua cai goi ngon ngu 'vie'
        print("CANH BAO: chua co goi 'vie' cua Tesseract, dung 'eng'", file=sys.stderr)
        return pytesseract.image_to_string(pil_image, lang="eng")


def read_pages(path: Path):
    """Sinh (so_trang, van_ban, da_dung_ocr). So trang bat dau tu 1."""
    from PIL import Image
    ext = path.suffix.lower()
    if ext in {".jpg", ".jpeg", ".png"}:
        yield 1, _ocr_image(Image.open(path)), True
        return
    import fitz  # PyMuPDF
    with fitz.open(path) as doc:
        for i, page in enumerate(doc, start=1):
            text = page.get_text()
            if len(text.strip()) >= MIN_TEXT_CHARS:
                yield i, text, False
            else:
                pix = page.get_pixmap(dpi=200)
                img = Image.frombytes("RGB", (pix.width, pix.height), pix.samples)
                yield i, _ocr_image(img), True


def sha256_of(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def classify_file(path, cfg=None) -> dict:
    path, cfg = Path(path), cfg or load_config()
    result = {"file": path.name, "sha256": sha256_of(path), "pages": [],
              "error": None}
    try:
        for page_no, text, used_ocr in read_pages(path):
            r = classify_text(text, cfg)
            result["pages"].append({
                "pageAnchor": page_no,
                "documentClass": r["documentClass"],
                "confidence": r["confidence"],
                "matchedKeywords": r["matchedKeywords"],
                "ocrUsed": used_ocr,
                "needsReview": r["documentClass"] == UNKNOWN,
            })
    except Exception as e:  # file hong/ma hoa: KHONG duoc bien mat khoi ket qua
        result["error"] = f"{type(e).__name__}: {e}"
    return result


def iter_files(target: Path):
    if target.is_file():
        yield target
    else:
        for p in sorted(target.rglob("*")):
            if p.is_file() and p.suffix.lower() in SUPPORTED:
                yield p


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("target")
    ap.add_argument("--out", default=None)
    args = ap.parse_args()
    cfg = load_config()
    results = [classify_file(p, cfg) for p in iter_files(Path(args.target))]
    out = json.dumps(results, ensure_ascii=False, indent=2)
    if args.out:
        Path(args.out).write_text(out, encoding="utf-8")
        print(f"Da ghi {len(results)} file -> {args.out}")
    else:
        print(out)


def process_documents(files: Sequence[object]) -> list[dict]:
    """Classify every page in each backend file and retain text for checkers."""
    cfg = load_config()
    results = []

    for file in files:
        pages = []
        sha256 = None
        error = None
        path = Path(file.filePath)

        try:
            sha256 = sha256_of(path)
            for page_no, text, used_ocr in read_pages(path):
                classification = classify_text(text, cfg)
                pages.append({
                    "pageAnchor": page_no,
                    "documentClass": classification["documentClass"],
                    "confidence": classification["confidence"],
                    "matchedKeywords": classification["matchedKeywords"],
                    "ocrUsed": used_ocr,
                    "needsReview": classification["documentClass"] == UNKNOWN,
                    "text": text,
                })
            if not pages:
                error = "ValueError: No pages were extracted from the file."
        except Exception as exc:  # Keep a failed file visible to the caller.
            error = f"{type(exc).__name__}: {exc}"

        results.append({
            "fileId": file.fileId,
            "fileName": file.fileName,
            "sha256": sha256,
            "pages": pages,
            "error": error,
        })

    return results


if __name__ == "__main__":
    sys.exit(main())