import cv2
import numpy as np
import fitz
import io
from typing import Dict, Any

def check_image_quality(file_path: str) -> Dict[str, Any]:
    try:
        img = None
        if file_path.lower().endswith(".pdf"):
            doc = fitz.open(file_path)
            if len(doc) > 0:
                pix = doc[0].get_pixmap(dpi=150)
                img_array = np.frombuffer(pix.samples, dtype=np.uint8).reshape(pix.height, pix.width, pix.n)
                if pix.n == 3:
                    img = cv2.cvtColor(img_array, cv2.COLOR_RGB2BGR)
                else:
                    img = cv2.cvtColor(img_array, cv2.COLOR_RGBA2BGR)
            doc.close()
        else:
            img = cv2.imread(file_path)

        if img is None:
            return {"status": "UNKNOWN", "pageAnchor": None, "reason": "Không đọc được ảnh/PDF"}
    except Exception as e:
        return {"status": "UNKNOWN", "pageAnchor": None, "reason": f"Lỗi: {str(e)}"}

    gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    laplacian_var = cv2.Laplacian(gray, cv2.CV_64F).var()
    
    BLUR_THRESHOLD = 100.0
    if laplacian_var < BLUR_THRESHOLD:
        return {
            "status": "BLURRY", "pageAnchor": "page_1",
            "reason": f"Ảnh mờ (Laplacian = {laplacian_var:.2f})"
        }
    
    return {"status": "VALID", "pageAnchor": "page_1", "reason": "Ảnh nét"}