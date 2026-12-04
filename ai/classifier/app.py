from pathlib import Path
import sys
import tempfile
from typing import Literal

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


DocumentClass = Literal[
    "NATIONAL_ID",
    "LABOR_CONTRACT",
    "BANK_STATEMENT",
    "LOAN_APPLICATION",
    "UNKNOWN",
]
FileStatus = Literal[
    "PENDING",
    "VALID",
    "MISSING_BACK_SIDE",
    "BLURRY",
    "PERIOD_GAP",
    "MISSING_SIGNATURE",
    "UNKNOWN",
]


class OcrPageResult(BaseModel):
    pageAnchor: int
    documentClass: DocumentClass
    confidence: float
    matchedKeywords: list[str]
    ocrUsed: bool
    needsReview: bool


class OcrFileResult(BaseModel):
    fileId: str
    fileName: str
    sha256: str | None
    fileStatus: FileStatus
    missingPeriod: str | None
    pageAnchor: int | None
    reason: str
    pages: list[OcrPageResult]
    error: str | None


class AnalyzeResponse(BaseModel):
    applicationId: str
    dossierVersion: int
    results: list[OcrFileResult]


app = FastAPI(title="Retail Loan AI Analyzer API")
statement_checker = StatementContractChecker()

_SUPPORTED_STATUSES = {
    "PENDING",
    "VALID",
    "MISSING_BACK_SIDE",
    "BLURRY",
    "PERIOD_GAP",
    "MISSING_SIGNATURE",
    "UNKNOWN",
}
_SUPPORTED_DOCUMENT_CLASSES = {
    "NATIONAL_ID",
    "LABOR_CONTRACT",
    "BANK_STATEMENT",
    "LOAN_APPLICATION",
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
_STATUS_REASONS = {
    "PENDING": "Chưa hoàn tất kiểm tra tài liệu.",
    "VALID": "Tài liệu đạt các kiểm tra hiện có.",
    "MISSING_BACK_SIDE": "Thiếu mặt sau CCCD/CMND.",
    "BLURRY": "Tài liệu bị mờ hoặc không đủ rõ để kiểm tra.",
    "PERIOD_GAP": "Sao kê lương bị thiếu kỳ.",
    "MISSING_SIGNATURE": "Không tìm thấy chữ ký hoặc dấu mộc bắt buộc.",
    "UNKNOWN": "Không nhận diện được tài liệu; cần rà soát thủ công.",
}
_MAX_UPLOAD_FILE_BYTES = 10 * 1024 * 1024
_MAX_UPLOAD_REQUEST_BYTES = 100 * 1024 * 1024


def _normalize_status(status: object) -> str:
    normalized = str(status or "UNKNOWN").strip().upper()
    return normalized if normalized in _SUPPORTED_STATUSES else "UNKNOWN"


def _normalize_document_class(document_class: object) -> str:
    normalized = str(document_class or "UNKNOWN").strip().upper()
    return (
        normalized
        if normalized in _SUPPORTED_DOCUMENT_CLASSES
        else "UNKNOWN"
    )


def _normalize_page_anchor(value: object, fallback: int | None) -> int | None:
    if isinstance(value, bool):
        return fallback
    if isinstance(value, int) and value > 0:
        return value
    if isinstance(value, str):
        try:
            anchor = int(value.strip())
        except ValueError:
            return fallback
        return anchor if anchor > 0 else fallback
    return fallback


def _normalize_page(page: dict, fallback_anchor: int) -> dict:
    normalized = dict(page)
    document_class = _normalize_document_class(page.get("documentClass"))
    normalized["documentClass"] = document_class
    normalized["pageAnchor"] = _normalize_page_anchor(
        page.get("pageAnchor"), fallback_anchor
    )
    normalized["needsReview"] = bool(page.get("needsReview", False)) or (
        document_class == "UNKNOWN"
    )
    return normalized


def _page_result(page: dict) -> OcrPageResult:
    return OcrPageResult(
        pageAnchor=page["pageAnchor"],
        documentClass=page["documentClass"],
        confidence=float(page.get("confidence") or 0.0),
        matchedKeywords=list(page.get("matchedKeywords") or []),
        ocrUsed=bool(page.get("ocrUsed", False)),
        needsReview=bool(page.get("needsReview", False)),
    )


def _normalize_missing_period(check_result: dict) -> str | None:
    value = (
        check_result.get("missingPeriod")
        or check_result.get("missing_period")
        or check_result.get("missing_months")
    )
    if isinstance(value, (list, tuple)):
        value = ", ".join(str(item).strip() for item in value if str(item).strip())
    if value is None:
        return None
    normalized = str(value).strip()
    return normalized or None


def _checker_outcome(check_result: dict, pages: list[dict]) -> dict:
    if not isinstance(check_result, dict):
        check_result = {}
    status = _normalize_status(check_result.get("status"))
    fallback_anchor = pages[0]["pageAnchor"] if pages else None
    raw_anchor = check_result.get(
        "pageAnchor", check_result.get("page_anchor")
    )
    reason = check_result.get("reason") or check_result.get("details")
    if not isinstance(reason, str) or not reason.strip():
        reason = _STATUS_REASONS[status]

    return {
        "fileStatus": status,
        "missingPeriod": (
            _normalize_missing_period(check_result)
            if status == "PERIOD_GAP"
            else None
        ),
        "pageAnchor": _normalize_page_anchor(raw_anchor, fallback_anchor),
        "reason": reason.strip(),
    }


def _analyze_file(
    file: FileData,
    analysis: dict,
    statement_check: dict | None = None,
    grouped_id_result: dict | None = None,
) -> OcrFileResult:
    pages = analysis.get("pages") or []
    response_pages = [_page_result(page) for page in pages]

    if analysis.get("error"):
        return OcrFileResult(
            fileId=file.fileId,
            fileName=file.fileName,
            sha256=analysis.get("sha256"),
            fileStatus="UNKNOWN",
            missingPeriod=None,
            pageAnchor=response_pages[0].pageAnchor if response_pages else None,
            reason="Không thể xử lý tệp bằng OCR.",
            pages=response_pages,
            error=analysis["error"],
        )

    pages_by_class = {}
    for page in pages:
        document_class = page["documentClass"]
        if document_class != "UNKNOWN":
            pages_by_class.setdefault(document_class, []).append(page)

    outcomes = []
    missing_months = []
    for document_class, classified_pages in pages_by_class.items():
        if document_class == "BANK_STATEMENT":
            check = statement_check or statement_checker.check_statement(
                classified_pages
            )
            outcome = _checker_outcome(check, classified_pages)
            outcomes.append(outcome)
            if outcome["missingPeriod"]:
                missing_months.append(outcome["missingPeriod"])
        elif document_class in {"LABOR_CONTRACT", "LOAN_APPLICATION"}:
            check = statement_checker.check_contract(classified_pages)
            outcomes.append(_checker_outcome(check, classified_pages))
        elif document_class == "NATIONAL_ID":
            if grouped_id_result is None:
                check_result = process_from_classifier_result(
                    file.filePath,
                    {"pages": pages},
                    include_ocr_text=False,
                )
            else:
                check_result = grouped_id_result
            outcomes.append(
                _checker_outcome(check_result, classified_pages)
            )

    fallback_page = next(
        (page for page in response_pages if page.needsReview),
        response_pages[0] if response_pages else None,
    )
    selected = (
        max(
            outcomes,
            key=lambda outcome: _STATUS_PRIORITY[outcome["fileStatus"]],
        )
        if outcomes
        else {
            "fileStatus": "UNKNOWN",
            "missingPeriod": None,
            "pageAnchor": fallback_page.pageAnchor if fallback_page else None,
            "reason": _STATUS_REASONS["UNKNOWN"],
        }
    )
    return OcrFileResult(
        fileId=file.fileId,
        fileName=file.fileName,
        sha256=analysis.get("sha256"),
        fileStatus=selected["fileStatus"],
        missingPeriod=", ".join(dict.fromkeys(missing_months)) or None,
        pageAnchor=selected["pageAnchor"],
        reason=selected["reason"],
        pages=response_pages,
        error=None,
    )


def _analyze_files(files: list[FileData], analyses: list[dict]) -> list[OcrFileResult]:
    if len(analyses) != len(files):
        raise RuntimeError("Classifier result count does not match request file count")

    normalized_analyses = []
    for analysis in analyses:
        normalized = dict(analysis)
        normalized["pages"] = [
            _normalize_page(page, index)
            for index, page in enumerate(analysis.get("pages") or [], start=1)
            if isinstance(page, dict)
        ]
        normalized_analyses.append(normalized)

    statement_pages = [
        page
        for analysis in normalized_analyses
        if not analysis.get("error")
        for page in analysis["pages"]
        if page["documentClass"] == "BANK_STATEMENT"
    ]
    statement_check = (
        statement_checker.check_statement(statement_pages)
        if statement_pages
        else None
    )

    pure_id_indices = [
        index
        for index, analysis in enumerate(normalized_analyses)
        if not analysis.get("error")
        and analysis["pages"]
        and all(
            page["documentClass"] == "NATIONAL_ID"
            for page in analysis["pages"]
        )
    ]
    recognized_id_exists = any(
        not analysis.get("error")
        and any(page["documentClass"] == "NATIONAL_ID" for page in analysis["pages"])
        for analysis in normalized_analyses
    )
    has_unknown_id_candidate = any(
        not analysis.get("error")
        and analysis["pages"]
        and all(
            page["documentClass"] in {"NATIONAL_ID", "UNKNOWN"}
            for page in analysis["pages"]
        )
        and any(page["documentClass"] == "UNKNOWN" for page in analysis["pages"])
        for analysis in normalized_analyses
    )
    grouped_id_indices = pure_id_indices
    if recognized_id_exists and has_unknown_id_candidate:
        grouped_id_indices = [
            index
            for index, analysis in enumerate(normalized_analyses)
            if not analysis.get("error")
            and analysis["pages"]
            and all(
                page["documentClass"] in {"NATIONAL_ID", "UNKNOWN"}
                for page in analysis["pages"]
            )
        ]

    grouped_id_result = None
    if len(grouped_id_indices) > 1 or (
        grouped_id_indices and has_unknown_id_candidate
    ):
        grouped_id_result = check_id_card(
            [files[index].filePath for index in grouped_id_indices],
            include_ocr_text=False,
        )
        checker_page_anchors = grouped_id_result.get("pageAnchor")
        if not isinstance(checker_page_anchors, dict):
            checker_page_anchors = grouped_id_result.get("page_anchor")
        if not isinstance(checker_page_anchors, dict):
            checker_page_anchors = {}
        detected_id_pages = {
            int(page_anchor)
            for side in ("front", "back")
            for page_anchor in (checker_page_anchors.get(side) or [])
            if str(page_anchor).isdigit()
        }
        page_offset = 0
        for index in grouped_id_indices:
            for page in normalized_analyses[index]["pages"]:
                # The ID checker reports zero-based page indices across its inputs.
                global_page_index = page_offset + page["pageAnchor"] - 1
                if (
                    global_page_index in detected_id_pages
                    and page["documentClass"] == "UNKNOWN"
                ):
                    page["documentClass"] = "NATIONAL_ID"
                    page["needsReview"] = False
            page_offset += len(normalized_analyses[index]["pages"])

    return [
        _analyze_file(
            file,
            analysis,
            statement_check=statement_check,
            grouped_id_result=(
                grouped_id_result if index in grouped_id_indices else None
            ),
        )
        for index, (file, analysis) in enumerate(
            zip(files, normalized_analyses, strict=True)
        )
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
