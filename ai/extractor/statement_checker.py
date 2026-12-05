import os
import re
import fitz  # PyMuPDF
import pytesseract
from PIL import Image
import io
from typing import List, Dict, Any

pytesseract.pytesseract.tesseract_cmd = r'C:\Program Files\Tesseract-OCR\tesseract.exe'

MONTH_YEAR_REGEX = re.compile(r"(?:tháng\s*)?(\d{1,2})[\s/\-\.](\d{4})", re.IGNORECASE)

def extract_text(file_path: str) -> str:
    if not os.path.exists(file_path):
        return ""
    text = ""
    try:
        if file_path.lower().endswith(".pdf"):
            doc = fitz.open(file_path)
            for page in doc:
                text += page.get_text()
            if len(text.strip()) < 50:
                text = ""
                for page in doc:
                    pix = page.get_pixmap(dpi=150)
                    img = Image.open(io.BytesIO(pix.tobytes("png")))
                    text += pytesseract.image_to_string(img, lang="vie+eng")
            doc.close()
        elif file_path.lower().endswith((".png", ".jpg", ".jpeg")):
            img = Image.open(file_path)
            text = pytesseract.image_to_string(img, lang="vie+eng")
    except Exception as e:
        print(f"Lỗi trích xuất text: {e}")
        return ""
    return text.strip()

def extract_months(text: str) -> List[tuple]:
    months = set()
    for match in MONTH_YEAR_REGEX.finditer(text):
        month, year = int(match.group(1)), int(match.group(2))
        if 1 <= month <= 12 and 2000 <= year <= 2030:
            months.add((year, month))
    return sorted(list(months))

def find_missing_months(months: List[tuple]) -> List[str]:
    if len(months) < 2: return []
    missing = []
    for i in range(len(months) - 1):
        curr_year, curr_month = months[i]
        next_year, next_month = months[i + 1]
        diff = (next_year - curr_year) * 12 + (next_month - curr_month)
        if diff > 1:
            for m in range(1, diff):
                gap_month = curr_month + m
                gap_year = curr_year
                if gap_month > 12:
                    gap_month -= 12
                    gap_year += 1
                missing.append(f"{gap_month:02d}/{gap_year}")
    return missing

def check_statement(text: str) -> Dict[str, Any]:
    if not text:
        return {"status": "UNKNOWN", "pageAnchor": None, "reason": "File không có chữ hoặc không đọc được"}

    months = extract_months(text)
    if len(months) < 3:
        return {
            "status": "PERIOD_GAP", "pageAnchor": "page_1",
            "missingPeriod": ["Cần 3 tháng liên tiếp"],
            "reason": f"Chỉ tìm thấy {len(months)} tháng"
        }
    
    missing = find_missing_months(months)
    if missing:
        return {
            "status": "PERIOD_GAP", "pageAnchor": "page_1",
            "missingPeriod": missing,
            "reason": f"Thiếu các tháng: {', '.join(missing)}"
        }
    
    return {"status": "VALID", "pageAnchor": "page_1", "reason": "Đủ 3 tháng liên tiếp"}