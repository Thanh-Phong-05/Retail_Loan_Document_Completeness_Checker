from fastapi import FastAPI, HTTPException
from pydantic import BaseModel
from typing import List, Optional
import os
import uvicorn

from ai.extractor.statement_checker import extract_text, check_statement
from ai.extractor.image_quality_checker import check_image_quality

app = FastAPI(title="Retail Loan AI Analyzer API")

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

        # Bóc chữ từ file
        raw_text = extract_text(file.storagePath)
        text_lower = raw_text.lower()

        if "sao kê" in text_lower or "sao ke" in text_lower or "statement" in text_lower:
            period_result = check_statement(raw_text)
            results.append(AnalyzeResultItem(
                documentClass="BANK_STATEMENT",
                fileStatus=period_result["status"],
                pageAnchor=period_result.get("pageAnchor"),
                missingPeriod=period_result.get("missingPeriod"),
                reason=period_result.get("reason")
            ))
        elif "căn cước" in text_lower or "cccd" in text_lower or "id card" in text_lower:
            quality_result = check_image_quality(file.storagePath)
            results.append(AnalyzeResultItem(
                documentClass="NATIONAL_ID",
                fileStatus=quality_result["status"],
                pageAnchor=quality_result.get("pageAnchor"),
                reason=quality_result.get("reason")
            ))
        elif "hợp đồng" in text_lower or "hop dong" in text_lower or "contract" in text_lower:
            results.append(AnalyzeResultItem(
                documentClass="LABOR_CONTRACT",
                fileStatus="VALID",
                pageAnchor="page_1",
                reason="Hợp đồng hợp lệ (Tạm thời)"
            ))
        else:
            debug_text = raw_text[:50].replace("\n", " ") if raw_text else "Không đọc được chữ nào"
            results.append(AnalyzeResultItem(
                documentClass="UNKNOWN",
                fileStatus="UNKNOWN",
                reason=f"Không nhận diện được. Text đọc được: {debug_text}..."
            ))

    return AnalyzeResponse(
        applicationId=request.applicationId,
        dossierVersion=request.dossierVersion,
        results=results
    )

if __name__ == "__main__":
    uvicorn.run("app:app", host="0.0.0.0", port=8000, reload=True)