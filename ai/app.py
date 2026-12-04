from fastapi import FastAPI, HTTPException
from pydantic import BaseModel
from typing import List, Optional
import os
import uvicorn

# Xử lý import linh hoạt tùy theo thư mục chạy
try:
    from ai.extractor.statement_checker import check_statement
    from ai.extractor.image_quality_checker import check_image_quality
except ImportError:
    from extractor.statement_checker import check_statement
    from extractor.image_quality_checker import check_image_quality

app = FastAPI(title="Retail Loan AI Analyzer API")

# ==== 1. ĐỊNH NGHĨA SCHEMA THEO API CONTRACT ====
class FileData(BaseModel):
    fileId: str
    fileName: str
    storagePath: str

class AnalyzeRequest(BaseModel):
    applicationId: str
    dossierVersion: int
    files: List[FileData]

class AnalyzeResultItem(BaseModel):
    documentClass: str
    fileStatus: str
    pageAnchor: Optional[str] = None
    missingPeriod: Optional[List[str]] = None
    reason: Optional[str] = None

class AnalyzeResponse(BaseModel):
    applicationId: str
    dossierVersion: int
    results: List[AnalyzeResultItem]

# ==== 2. ENDPOINT XỬ LÝ CHÍNH ====
@app.post("/api/ai/analyze", response_model=AnalyzeResponse)
async def analyze_dossier(request: AnalyzeRequest):
    if not request.files:
        raise HTTPException(status_code=400, detail="Không có file nào được cung cấp")

    results = []

    for file in request.files:
        if not os.path.exists(file.storagePath):
            results.append(AnalyzeResultItem(
                documentClass="UNKNOWN",
                fileStatus="UNKNOWN",
                reason=f"Không tìm thấy file: {file.storagePath}"
            ))
            continue

        file_name_lower = file.fileName.lower()
        
        if "sao_ke" in file_name_lower or "statement" in file_name_lower:
            period_result = check_statement(file.storagePath)
            results.append(AnalyzeResultItem(
                documentClass="BANK_STATEMENT",
                fileStatus=period_result["status"],
                pageAnchor=period_result.get("pageAnchor"),
                missingPeriod=period_result.get("missingPeriod"),
                reason=period_result.get("reason")
            ))

        elif "cccd" in file_name_lower or "id_card" in file_name_lower or "img" in file_name_lower:
            quality_result = check_image_quality(file.storagePath)
            results.append(AnalyzeResultItem(
                documentClass="NATIONAL_ID",
                fileStatus=quality_result["status"],
                pageAnchor=quality_result.get("pageAnchor"),
                reason=quality_result.get("reason")
            ))

        elif "hop_dong" in file_name_lower or "contract" in file_name_lower:
            results.append(AnalyzeResultItem(
                documentClass="LABOR_CONTRACT",
                fileStatus="VALID",
                pageAnchor="page_1",
                reason="Hợp đồng hợp lệ (Tạm thời)"
            ))

        else:
            results.append(AnalyzeResultItem(
                documentClass="UNKNOWN",
                fileStatus="UNKNOWN",
                reason="Không nhận diện được loại tài liệu"
            ))

    return AnalyzeResponse(
        applicationId=request.applicationId,
        dossierVersion=request.dossierVersion,
        results=results
    )

if __name__ == "__main__":
    uvicorn.run("app:app", host="0.0.0.0", port=8000, reload=True)