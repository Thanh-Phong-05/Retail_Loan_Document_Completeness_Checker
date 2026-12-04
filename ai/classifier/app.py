from pathlib import Path
import sys
import tempfile

import uvicorn
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from pydantic import AliasChoices, BaseModel, Field

PROJECT_ROOT = Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from ai.classifier.classifier import SUPPORTED, process_documents
from ai.classifier.statement_contract_checker import StatementContractChecker
from ai.extractor.id_card_checker import check_id_card, process_from_classifier_result


class FileData(BaseModel):
    fileId: str
    fileName: str
    filePath: str = Field(
        validation_alias=AliasChoices("filePath", "storagePath")
    )


class AnalyzeRequest(BaseModel):
    applicationId: str
    dossierVersion: int
    files: list[FileData]


class OcrPageResult(BaseModel):
    pageAnchor: int
    documentClass: str
    confidence: float
    matchedKeywords: list[str]
    ocrUsed: bool
    needsReview: bool


class OcrFileResult(BaseModel):
    fileId: str
    fileName: str
    sha256: str | None
    status: str
    missingPeriod: str | None
    pages: list[OcrPageResult]
    error: str | None


class AnalyzeResponse(BaseModel):
    applicationId: str
    dossierVersion: int
    results: list[OcrFileResult]


app = FastAPI(title="Retail Loan AI Analyzer API")
statement_checker = StatementContractChecker()

_SUPPORTED_STATUSES = {
    "VALID",
    "MISSING_BACK_SIDE",
    "BLURRY",
    "PERIOD_GAP",
    "MISSING_SIGNATURE",
    "PENDING",
    "UNKNOWN",
}
_STATUS_PRIORITY = {
    "VALID": 0,
    "PENDING": 1,
    "MISSING_SIGNATURE": 2,
    "BLURRY": 3,
    "PERIOD_GAP": 4,
    "MISSING_BACK_SIDE": 5,
    "UNKNOWN": 6,
}
_MAX_UPLOAD_FILE_BYTES = 10 * 1024 * 1024
_MAX_UPLOAD_REQUEST_BYTES = 100 * 1024 * 1024


def _normalize_status(status: object) -> str:
    normalized = str(status or "UNKNOWN").upper()
    return normalized if normalized in _SUPPORTED_STATUSES else "UNKNOWN"


def _normalize_id_status(result: dict) -> str:
    status = _normalize_status(result.get("status"))
    return status if status in {"VALID", "MISSING_BACK_SIDE", "BLURRY"} else "UNKNOWN"


def _page_result(page: dict) -> OcrPageResult:
    return OcrPageResult(
        pageAnchor=int(page["pageAnchor"]),
        documentClass=str(page.get("documentClass") or "UNKNOWN"),
        confidence=float(page.get("confidence") or 0.0),
        matchedKeywords=list(page.get("matchedKeywords") or []),
        ocrUsed=bool(page.get("ocrUsed", False)),
        needsReview=bool(page.get("needsReview", False)),
    )


def _analyze_file(
    file: FileData,
    analysis: dict,
    statement_check: dict | None = None,
    grouped_id_status: str | None = None,
) -> OcrFileResult:
    pages = analysis["pages"]
    response_pages = [_page_result(page) for page in pages]

    if analysis.get("error"):
        return OcrFileResult(
            fileId=file.fileId,
            fileName=file.fileName,
            sha256=analysis.get("sha256"),
            status="UNKNOWN",
            missingPeriod=None,
            pages=response_pages,
            error=analysis["error"],
        )

    pages_by_class = {}
    for page in pages:
        document_class = page.get("documentClass", "UNKNOWN")
        if document_class != "UNKNOWN":
            pages_by_class.setdefault(document_class, []).append(page)

    statuses = []
    missing_months = []
    for document_class, classified_pages in pages_by_class.items():
        if document_class == "BANK_STATEMENT":
            check = statement_check or statement_checker.check_statement(
                classified_pages
            )
            statuses.append(_normalize_status(check.get("status")))
            missing_months.extend(check.get("missing_months") or [])
        elif document_class in {"LABOR_CONTRACT", "LOAN_APPLICATION"}:
            check = statement_checker.check_contract(classified_pages)
            statuses.append(_normalize_status(check.get("status")))
        elif document_class == "NATIONAL_ID":
            if grouped_id_status is None:
                check = process_from_classifier_result(
                    file.filePath,
                    {"pages": pages},
                    include_ocr_text=False,
                )
                id_status = _normalize_id_status(check)
            else:
                id_status = grouped_id_status
            statuses.append(id_status)

    status = max(statuses, key=_STATUS_PRIORITY.get) if statuses else "UNKNOWN"
    return OcrFileResult(
        fileId=file.fileId,
        fileName=file.fileName,
        sha256=analysis.get("sha256"),
        status=status,
        missingPeriod=", ".join(dict.fromkeys(missing_months)) or None,
        pages=response_pages,
        error=None,
    )


def _analyze_files(files: list[FileData], analyses: list[dict]) -> list[OcrFileResult]:
    if len(analyses) != len(files):
        raise RuntimeError("Classifier result count does not match request file count")

    statement_pages = [
        page
        for analysis in analyses
        if not analysis.get("error")
        for page in analysis["pages"]
        if page.get("documentClass") == "BANK_STATEMENT"
    ]
    statement_check = (
        statement_checker.check_statement(statement_pages)
        if statement_pages
        else None
    )

    pure_id_indices = [
        index
        for index, analysis in enumerate(analyses)
        if not analysis.get("error")
        and analysis["pages"]
        and all(page.get("documentClass") == "NATIONAL_ID" for page in analysis["pages"])
    ]
    grouped_id_status = None
    if len(pure_id_indices) > 1:
        group_result = check_id_card(
            [files[index].filePath for index in pure_id_indices],
            include_ocr_text=False,
        )
        grouped_id_status = _normalize_id_status(group_result)

    return [
        _analyze_file(
            file,
            analysis,
            statement_check=statement_check,
            grouped_id_status=(
                grouped_id_status if index in pure_id_indices else None
            ),
        )
        for index, (file, analysis) in enumerate(zip(files, analyses, strict=True))
    ]


@app.post("/api/ai/analyze", response_model=AnalyzeResponse)
async def analyze_dossier(request: AnalyzeRequest) -> AnalyzeResponse:
    if not request.files:
        raise HTTPException(status_code=400, detail="No files were provided")

    for file in request.files:
        if not Path(file.filePath).is_file():
            raise HTTPException(
                status_code=404,
                detail=f"File not found: {file.fileName}",
            )

    analyses = process_documents(request.files)

    return AnalyzeResponse(
        applicationId=request.applicationId,
        dossierVersion=request.dossierVersion,
        results=_analyze_files(request.files, analyses),
    )


@app.post("/api/ai/analyze-upload", response_model=AnalyzeResponse)
async def analyze_uploaded_files(
    applicationId: str = Form(...),
    dossierVersion: int = Form(...),
    files: list[UploadFile] = File(...),
) -> AnalyzeResponse:
    if not files:
        raise HTTPException(status_code=400, detail="No files were provided")

    total_bytes = 0
    request_files = []
    with tempfile.TemporaryDirectory(prefix="retail-loan-ai-") as temp_dir:
        for index, upload in enumerate(files):
            file_name = Path(upload.filename or "").name
            suffix = Path(file_name).suffix.lower()
            if suffix not in SUPPORTED:
                raise HTTPException(
                    status_code=415,
                    detail=f"Unsupported file type: {file_name or index + 1}",
                )

            destination = Path(temp_dir) / f"upload-{index + 1}{suffix}"
            file_bytes = 0
            with destination.open("wb") as output:
                while chunk := await upload.read(1024 * 1024):
                    file_bytes += len(chunk)
                    total_bytes += len(chunk)
                    if file_bytes > _MAX_UPLOAD_FILE_BYTES:
                        raise HTTPException(
                            status_code=413,
                            detail=f"File exceeds 10 MB: {file_name}",
                        )
                    if total_bytes > _MAX_UPLOAD_REQUEST_BYTES:
                        raise HTTPException(
                            status_code=413,
                            detail="Upload exceeds 100 MB total",
                        )
                    output.write(chunk)

            if file_bytes == 0:
                raise HTTPException(
                    status_code=400,
                    detail=f"File is empty: {file_name}",
                )

            request_files.append(
                FileData(
                    fileId=f"upload-{index + 1}",
                    fileName=file_name or f"upload-{index + 1}{suffix}",
                    filePath=str(destination),
                )
            )

        analyses = process_documents(request_files)
        results = _analyze_files(request_files, analyses)

    return AnalyzeResponse(
        applicationId=applicationId,
        dossierVersion=dossierVersion,
        results=results,
    )


if __name__ == "__main__":
    uvicorn.run("ai.classifier.app:app", host="0.0.0.0", port=8000, reload=True)
