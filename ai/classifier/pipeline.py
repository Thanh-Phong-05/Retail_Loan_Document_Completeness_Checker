"""pipeline.py - AI/OCR: phan loai -> tach trang -> chong trung -> trich xuat truong.

Dung:
  python pipeline.py <file_hoac_thu_muc> [--out result.json] [--split-dir out_pdf]

Dau ra moi file:
  pages     : tung trang (documentClass, confidence, duplicateOf, ...)
  segments  : cac tai lieu con sau khi tach PDF hon hop (pageStart/pageEnd, fields, statementMonths)
  error     : file hong/ma hoa -> ghi lai, KHONG bo qua
Truong du lieu co 3 lop: raw_value / normalized_value / verified_value (luon None tu AI).
"""
import argparse
import json
import sys
from pathlib import Path

try:
    from .classifier import (UNKNOWN, classify_text, iter_files, load_config,
                            read_pages, sha256_of)
except ImportError:  # chay truc tiep (python pipeline.py)
    from classifier import (UNKNOWN, classify_text, iter_files, load_config,
                            read_pages, sha256_of)
try:
    from .dedupe import account_number, find_duplicates, page_hash, statement_months
except ImportError:  # chay truc tiep (python pipeline.py)
    from dedupe import account_number, find_duplicates, page_hash, statement_months
try:
    from .field_extractor import extract_fields, merge_document_fields
except ImportError:  # chay truc tiep (python pipeline.py)
    from field_extractor import extract_fields, merge_document_fields

INHERIT_MAX_GAP = 1   # so trang UNKNOWN toi da duoc "ke thua" lop cua trang truoc/sau


# ---------------- tach segment ----------------
def build_segments(pages: list) -> list:
    """pages: list dict da co documentClass + text. Tra ve list segment lien tiep.

    Quy tac:
      1. Trang lien tiep cung lop -> cung segment.
      2. BANK_STATEMENT doi so tai khoan -> segment moi (2 sao ke khac nhau).
      3. Trang UNKNOWN nam GIUA 2 trang cung lop (toi da INHERIT_MAX_GAP trang)
         -> ke thua lop do (vd trang tiep tuc sao ke chi co bang giao dich), danh dau inherited.
      4. UNKNOWN con lai -> segment UNKNOWN rieng (needsReview).
    """
    classes = [p["documentClass"] for p in pages]
    inherited = [False] * len(pages)
    i = 0
    while i < len(pages):
        if classes[i] == UNKNOWN:
            j = i
            while j < len(pages) and classes[j] == UNKNOWN:
                j += 1
            before = classes[i - 1] if i > 0 else None
            after = classes[j] if j < len(pages) else None
            if before and before == after and (j - i) <= INHERIT_MAX_GAP:
                for k in range(i, j):
                    classes[k], inherited[k] = before, True
            i = j
        else:
            i += 1

    segments, cur = [], None
    for idx, p in enumerate(pages):
        acct = account_number(p["text"]) if classes[idx] == "BANK_STATEMENT" else None
        new = (cur is None or classes[idx] != cur["documentClass"]
               or (acct and cur["account"] and acct != cur["account"]))
        if new:
            cur = {"documentClass": classes[idx], "pageStart": p["page"], "pageEnd": p["page"],
                   "pages": [idx], "account": acct, "inheritedPages": []}
            segments.append(cur)
        else:
            cur["pageEnd"] = p["page"]
            cur["pages"].append(idx)
            cur["account"] = cur["account"] or acct
        if inherited[idx]:
            cur["inheritedPages"].append(p["page"])
    return segments


def write_split_pdfs(path: Path, segments: list, out_dir: Path) -> None:
    """Moi segment (tru UNKNOWN khong co noi dung) -> 1 file PDF rieng. Chi ap dung cho PDF."""
    import fitz
    out_dir.mkdir(parents=True, exist_ok=True)
    with fitz.open(path) as src:
        for n, seg in enumerate(segments, 1):
            name = (f"{path.stem}_part{n:02d}_{seg['documentClass']}"
                    f"_p{seg['pageStart']}-{seg['pageEnd']}.pdf")
            with fitz.open() as dst:
                dst.insert_pdf(src, from_page=seg["pageStart"] - 1, to_page=seg["pageEnd"] - 1)
                dst.save(out_dir / name)
            seg["splitFile"] = name


# ---------------- phan tich cac trang da doc (dung chung cho CLI va API) ----------------
def analyze_pages(pages: list, file_name: str = "file") -> dict:
    """pages: list dict {pageAnchor, text, documentClass, confidence, matchedKeywords, ocrUsed}
    (chinh la dau ra cua classifier.process_documents). Tra ve:
      {"pages":    [{pageAnchor, pageHash, isDuplicate, duplicateOf, duplicateReason, segmentIndex, ...}],
       "segments": [{documentClass, pageStart, pageEnd, fields, statementMonths, ...}]}
    KHONG doi documentClass goc cua trang (Backend dang dua vao do)."""
    raw_pages = [{"file": file_name, "page": p["pageAnchor"], "text": p.get("text") or "",
                  "ocr": bool(p.get("ocrUsed")), "documentClass": p["documentClass"],
                  "confidence": p.get("confidence", 0.0),
                  "matchedKeywords": p.get("matchedKeywords", [])} for p in pages]
    segments = build_segments(raw_pages)
    seg_of = {pi: n for n, s in enumerate(segments) for pi in s["pages"]}
    dups = find_duplicates([dict(p, documentClass=segments[seg_of[i]]["documentClass"])
                            for i, p in enumerate(raw_pages)])

    out_pages = []
    for idx, p in enumerate(raw_pages):
        seg = segments[seg_of[idx]]
        d = dups.get((p["file"], p["page"]))
        out_pages.append({
            "pageAnchor": p["page"], "pageHash": page_hash(p["text"]),
            "documentClass": seg["documentClass"], "originalClass": p["documentClass"],
            "confidence": p["confidence"], "matchedKeywords": p["matchedKeywords"],
            "ocrUsed": p["ocr"], "segmentIndex": seg_of[idx],
            "inheritedClass": p["page"] in seg["inheritedPages"],
            "isDuplicate": bool(d),
            "duplicateOf": d["duplicateOf"][1] if d else None,
            "duplicateReason": d["reason"] if d else None,
            "needsReview": seg["documentClass"] == UNKNOWN or p["page"] in seg["inheritedPages"],
        })

    out_segments = []
    for seg in segments:
        page_fields, months = [], set()
        for idx in seg["pages"]:
            p = raw_pages[idx]
            if (p["file"], p["page"]) in dups:   # trang trung khong dong gop truong / so thang
                continue
            page_fields += extract_fields(p["text"], seg["documentClass"], p["page"], p["ocr"])
            if seg["documentClass"] == "BANK_STATEMENT":
                months |= statement_months(p["text"])
        o = {k: seg[k] for k in ("documentClass", "pageStart", "pageEnd", "inheritedPages")}
        o["pageCount"] = len(seg["pages"])
        o["fields"] = merge_document_fields(page_fields)
        if seg["documentClass"] == "BANK_STATEMENT":
            o["statementMonths"] = sorted(months)
            o["duplicatePages"] = [raw_pages[i]["page"] for i in seg["pages"]
                                   if (raw_pages[i]["file"], raw_pages[i]["page"]) in dups]
        o["needsReview"] = (seg["documentClass"] == UNKNOWN or bool(seg["inheritedPages"])
                            or any(f["needsReview"] for f in o["fields"]))
        out_segments.append(o)
    return {"pages": out_pages, "segments": out_segments}


# ---------------- xu ly 1 file (CLI) ----------------
def process_file(path, cfg=None, split_dir=None) -> dict:
    path, cfg = Path(path), cfg or load_config()
    result = {"file": path.name, "sha256": sha256_of(path), "pages": [], "segments": [],
              "error": None}
    try:
        pages = []
        for page_no, text, used_ocr in read_pages(path):
            r = classify_text(text, cfg)
            pages.append({"pageAnchor": page_no, "text": text, "ocrUsed": used_ocr,
                          "documentClass": r["documentClass"], "confidence": r["confidence"],
                          "matchedKeywords": r["matchedKeywords"]})
    except Exception as e:                       # hong / ma hoa: phai ghi lai
        result["error"] = f"{type(e).__name__}: {e}"
        return result
    result.update(analyze_pages(pages, path.name))
    if split_dir and path.suffix.lower() == ".pdf" and len(result["segments"]) > 1:
        try:
            write_split_pdfs(path, result["segments"], Path(split_dir))
        except Exception as e:
            result["error"] = f"SplitError: {type(e).__name__}: {e}"
    return result


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("target")
    ap.add_argument("--out", default=None)
    ap.add_argument("--split-dir", default=None)
    args = ap.parse_args()
    cfg = load_config()
    results = [process_file(p, cfg, args.split_dir) for p in iter_files(Path(args.target))]
    out = json.dumps(results, ensure_ascii=False, indent=2)
    if args.out:
        Path(args.out).write_text(out, encoding="utf-8")
        print(f"Da ghi {len(results)} file -> {args.out}")
    else:
        print(out)


if __name__ == "__main__":
    sys.exit(main())
