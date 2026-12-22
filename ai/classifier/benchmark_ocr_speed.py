import json
import time
from pathlib import Path

import fitz  # PyMuPDF
import pipeline

SAMPLE_DIR = Path(__file__).parent / "sample"
OUT_MD = Path(__file__).resolve().parents[2] / "docs" / "handover" / "benchmark_ocr_speed.md"
OUT_JSON = OUT_MD.with_suffix(".json")

TARGET_SEC_PER_PAGE = 3.0

results = []
for pdf in sorted(SAMPLE_DIR.glob("*.pdf")):
    doc = fitz.open(str(pdf))
    n_pages = len(doc)
    doc.close()

    t0 = time.perf_counter()
    try:
        res = pipeline.process_file(str(pdf))
        elapsed = time.perf_counter() - t0
        pages = len(res.get("pages", [])) or n_pages
        sec_per_page = elapsed / max(pages, 1)
        results.append({
            "file": pdf.name,
            "pages": pages,
            "seconds": round(elapsed, 3),
            "secPerPage": round(sec_per_page, 3),
            "meetsTarget": sec_per_page < TARGET_SEC_PER_PAGE,
        })
    except Exception as e:
        results.append({
            "file": pdf.name,
            "pages": n_pages,
            "error": str(e),
            "meetsTarget": False,
        })

OUT_MD.parent.mkdir(parents=True, exist_ok=True)
OUT_JSON.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")

lines = [
    "# Báo cáo benchmark tốc độ OCR/trích xuất AI (Sprint 5 - Task #9)",
    "",
    f"- Ngưỡng yêu cầu: < {TARGET_SEC_PER_PAGE}s/trang",
    f"- Số file kiểm thử: {len(results)}",
    "",
    "| File | Số trang | Tổng (s) | Giây/trang | Đạt |",
    "|---|---:|---:|---:|---|",
]
for r in results:
    if "error" in r:
        lines.append(f"| {r['file']} | {r['pages']} | ERROR | ERROR | ❌ |")
    else:
        ok = "✅" if r["meetsTarget"] else "❌"
        lines.append(f"| {r['file']} | {r['pages']} | {r['seconds']} | {r['secPerPage']} | {ok} |")

lines += ["", f"File JSON chi tiết: `{OUT_JSON.name}`", ""]
OUT_MD.write_text("\n".join(lines), encoding="utf-8")

print("\n".join(lines))
print(f"\nĐã ghi báo cáo: {OUT_MD}")
