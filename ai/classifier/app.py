from pathlib import Path
import sys
import tempfile
from typing import Literal, Optional
import os
from concurrent.futures import ThreadPoolExecutor, TimeoutError as FuturesTimeout

# Timeout tối đa cho 1 batch AI (giây); override bằng biến môi trường
AI_BATCH_TIMEOUT_SECONDS = float(os.getenv("AI_BATCH_TIMEOUT_SECONDS", "30"))

import cv2
import numpy as np
import uvicorn
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from starlette.concurrency import run_in_threadpool
from pydantic import AliasChoices, BaseModel, Field

try:
    import fitz  # PyMuPDF
except ImportError:
    fitz = None

PROJECT_ROOT = Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from ai.classifier.classifier import SUPPORTED, process_documents, sha256_of
from ai.classifier.pipeline import analyze_pages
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
    statementMonths: int = Field(
        default=3,
        ge=1,
        le=24,
        validation_alias=AliasChoices("statementMonths", "requiredStatementMonths", "periodMonths"),
    )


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
    "ENCRYPTED",
    "CORRUPT",
    "UNSUPPORTED",
    "UNKNOWN",
    "TIMEOUT",
]


class OcrPageResult(BaseModel):
    pageAnchor: int
    documentClass: DocumentClass
    confidence: float
    matchedKeywords: list[str]
    ocrUsed: bool
    needsReview: bool
    # --- SPRINT 4 (AI/OCR trich xuat & tach trang): truong tuy chon, khong anh huong client cu ---
    pageHash: str | None = None
    isDuplicate: bool | None = None
    duplicateOf: int | None = None
    duplicateReason: str | None = None
    segmentIndex: int | None = None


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
    reviewHint: str | None = None
    signatureHintOnly: bool | None = None
    # tai lieu da tach + 15 truong (raw/normalized/verified) - xem docs/ai-extraction-response.md
    segments: list[dict] | None = None


class AnalyzeResponse(BaseModel):
    applicationId: str
    dossierVersion: int
    results: list[OcrFileResult]


app = FastAPI(title="Retail Loan AI Analyzer API")
statement_checker = StatementContractChecker(default_required_months=3)

_SUPPORTED_STATUSES = {
    "PENDING",
    "VALID",
    "MISSING_BACK_SIDE",
    "BLURRY",
    "PERIOD_GAP",
    "MISSING_SIGNATURE",
    "ENCRYPTED",
    "CORRUPT",
    "UNSUPPORTED",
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
    "UNSUPPORTED": 7,
    "CORRUPT": 8,
    "ENCRYPTED": 9,
    "TIMEOUT": 10,
}
_STATUS_REASONS = {
    "PENDING": "Chưa hoàn tất kiểm tra tài liệu.",
    "VALID": "Tài liệu đạt các kiểm tra hiện có.",
    "MISSING_BACK_SIDE": "Thiếu mặt sau CCCD/CMND.",
    "BLURRY": "Tài liệu bị mờ hoặc không đủ rõ để kiểm tra.",
    "PERIOD_GAP": "Sao kê lương bị thiếu kỳ.",
    "MISSING_SIGNATURE": "Không tìm thấy từ khóa vùng ký/đóng dấu; cần cán bộ kiểm tra.",
    "ENCRYPTED": "Tệp PDF được đặt mật khẩu bảo vệ. Vui lòng gỡ mật khẩu trước khi tải lên.",
    "CORRUPT": "Tệp rỗng hoặc bị hỏng cấu trúc, không thể đọc được.",
    "UNSUPPORTED": "Định dạng tệp không được hỗ trợ.",
    "UNKNOWN": "Không nhận diện được tài liệu; cần rà soát thủ công.",
    "TIMEOUT": "Dịch vụ AI xử lý vượt quá thời gian cho phép; cần cán bộ kiểm tra thủ công.",
}
_MAX_UPLOAD_FILE_BYTES = 10 * 1024 * 1024
_MAX_UPLOAD_REQUEST_BYTES = 100 * 1024 * 1024
_BLUR_LAPLACIAN_THRESHOLD = 100.0


def _blurred_scan_panel(page) -> bool:
    """A sharp caption can mask a severely blurred scan. Inspect the visible image, excluding edges."""
    if len(page.get_text("text").strip()) > 180:
        return False
    images = page.get_image_info()
    if len(images) != 1 or page.rotation:
        return False
    box = fitz.Rect(images[0]["bbox"]) & page.rect
    if box.is_empty or box.get_area() < 0.20 * page.rect.get_area():
        return False
    if min(box.width, box.height) < 120 or box.get_area() > 1_200_000:
        return False
    pix = page.get_pixmap(dpi=120, clip=box, colorspace=fitz.csGRAY, alpha=False)
    panel = np.frombuffer(pix.samples, dtype=np.uint8).reshape(pix.height, pix.width)[5:-5, 5:-5]
    # Only flag severe loss of detail. A solid colour or blank area is not proof of blur.
    return bool(panel.std() >= 10 and cv2.Laplacian(panel, cv2.CV_64F).var() < 10)


def inspect_input_file(file_path: str | Path, file_name: str | None = None) -> dict:
    """Kiểm tra an toàn trước khi chạy OCR: UNSUPPORTED / CORRUPT / ENCRYPTED / BLURRY."""
    path = Path(file_path)
    name = file_name or path.name
    suffix = path.suffix.lower()

    if suffix not in SUPPORTED:
        return {
            "ok": False,
            "fileStatus": "UNSUPPORTED",
            "reason": f"Định dạng không hỗ trợ: {suffix or 'unknown'} ({name}).",
            "error": "UNSUPPORTED_FILE_TYPE",
        }

    if not path.exists() or not path.is_file():
        return {
            "ok": False,
            "fileStatus": "CORRUPT",
            "reason": f"Không tìm thấy tệp hoặc đường dẫn không hợp lệ: {name}.",
            "error": "FILE_NOT_FOUND",
        }

    try:
        size = path.stat().st_size
    except OSError as exc:
        return {
            "ok": False,
            "fileStatus": "CORRUPT",
            "reason": f"Không thể truy cập tệp {name}: {exc}",
            "error": "FILE_STAT_ERROR",
        }

    if size == 0:
        return {
            "ok": False,
            "fileStatus": "CORRUPT",
            "reason": f"Tệp rỗng (0 byte): {name}.",
            "error": "EMPTY_FILE",
        }

    if suffix == ".pdf":
        if fitz is None:
            return {"ok": True}
        doc = None
        try:
            doc = fitz.open(str(path))
            if doc.needs_pass:
                return {
                    "ok": False,
                    "fileStatus": "ENCRYPTED",
                    "reason": "Tệp PDF được đặt mật khẩu bảo vệ.",
                    "error": "PDF_ENCRYPTED",
                }
            if len(doc) == 0:
                return {
                    "ok": False,
                    "fileStatus": "CORRUPT",
                    "reason": "Tệp PDF không có trang nào.",
                    "error": "PDF_NO_PAGES",
                }
            pix = doc[0].get_pixmap(dpi=120)
            arr = np.frombuffer(pix.samples, dtype=np.uint8).reshape(
                pix.height, pix.width, pix.n
            )
            gray = (
                cv2.cvtColor(arr, cv2.COLOR_RGB2GRAY)
                if pix.n == 3
                else cv2.cvtColor(arr, cv2.COLOR_RGBA2GRAY)
            )
            lap_var = float(cv2.Laplacian(gray, cv2.CV_64F).var())
            if lap_var >= _BLUR_LAPLACIAN_THRESHOLD and len(doc) <= 10 and all(
                _blurred_scan_panel(page) for page in doc
            ):
                return {
                    "ok": False, "fileStatus": "BLURRY", "page_count": len(doc),
                    "reason": "Ảnh chứng từ trong PDF bị mờ, cần cán bộ đối chiếu từng trang.",
                    "error": None,
                }
            if lap_var < _BLUR_LAPLACIAN_THRESHOLD:
                return {
                    "ok": False,
                    "fileStatus": "BLURRY",
                    "page_count": len(doc),
                    "reason": f"Trang đầu PDF bị mờ (Laplacian={lap_var:.2f} < {_BLUR_LAPLACIAN_THRESHOLD:.0f}).",
                    "error": None,
                }
        except Exception as exc:
            msg = str(exc).lower()
            if "encrypt" in msg or "password" in msg or "pass" in msg:
                return {
                    "ok": False,
                    "fileStatus": "ENCRYPTED",
                    "reason": "Tệp PDF được đặt mật khẩu bảo vệ.",
                    "error": "PDF_ENCRYPTED",
                }
            return {
                "ok": False,
                "fileStatus": "CORRUPT",
                "reason": f"Tệp PDF bị hỏng cấu trúc: {name}.",
                "error": f"PDF_CORRUPT: {type(exc).__name__}",
            }
        finally:
            if doc is not None:
                try:
                    doc.close()
                except Exception:
                    pass
    else:
        img = cv2.imread(str(path))
        if img is None or img.size == 0:
            return {
                "ok": False,
                "fileStatus": "CORRUPT",
                "reason": f"Tệp ảnh bị hỏng hoặc không thể giải mã: {name}.",
                "error": "IMAGE_CORRUPT",
            }
        gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
        lap_var = float(cv2.Laplacian(gray, cv2.CV_64F).var())
        if lap_var < _BLUR_LAPLACIAN_THRESHOLD:
            return {
                "ok": False,
                "fileStatus": "BLURRY",
                "reason": f"Ảnh bị mờ (Laplacian={lap_var:.2f} < {_BLUR_LAPLACIAN_THRESHOLD:.0f}).",
                "error": None,
            }

    return {"ok": True}


def _normalize_status(status: object) -> str:
    normalized = str(status or "UNKNOWN").strip().upper()
    return normalized if normalized in _SUPPORTED_STATUSES else "UNKNOWN"


def _normalize_document_class(document_class: object) -> str:
    normalized = str(document_class or "UNKNOWN").strip().upper()
    return normalized if normalized in _SUPPORTED_DOCUMENT_CLASSES else "UNKNOWN"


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


_EXTRA_PAGE_KEYS = ("pageHash", "isDuplicate", "duplicateOf", "duplicateReason", "segmentIndex")


def _extract_safe(pages: list[dict]) -> dict | None:
    """Trich xuat truong + tach trang + chong trung. Loi o day KHONG duoc lam hong ket qua cu."""
    try:
        return analyze_pages(pages)
    except Exception:
        return None


def _page_result(page: dict, extra: dict | None = None) -> OcrPageResult:
    extra = {k: extra[k] for k in _EXTRA_PAGE_KEYS if extra and k in extra}
    return OcrPageResult(
        **extra,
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
    raw_anchor = check_result.get("pageAnchor", check_result.get("page_anchor"))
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
        "reviewHint": check_result.get("review_hint") or check_result.get("reviewHint"),
        "signatureHintOnly": check_result.get("signature_hint_only"),
    }


def _analyze_file(
    file: FileData,
    analysis: dict,
    statement_check: dict | None = None,
    grouped_id_result: dict | None = None,
    statement_months: int = 3,
) -> OcrFileResult:
    pages = analysis.get("pages") or []
    response_pages = [_page_result(page) for page in pages]

    if analysis.get("error"):
        err_status = _normalize_status(analysis.get("fileStatus") or "UNKNOWN")
        return OcrFileResult(
            fileId=file.fileId,
            fileName=file.fileName,
            sha256=analysis.get("sha256"),
            fileStatus=err_status,
            missingPeriod=None,
            pageAnchor=response_pages[0].pageAnchor if response_pages else None,
            reason=analysis.get("reason") or _STATUS_REASONS[err_status],
            pages=response_pages,
            error=analysis["error"],
        )

    extraction = _extract_safe(pages)
    if extraction:
        extras = {p["pageAnchor"]: p for p in extraction["pages"]}
        response_pages = [_page_result(page, extras.get(page["pageAnchor"])) for page in pages]

    pages_by_class = {}
    for page in pages:
        document_class = page["documentClass"]
        if document_class != "UNKNOWN":
            pages_by_class.setdefault(document_class, []).append(page)

    outcomes = []
    missing_months = []
    for document_class, classified_pages in pages_by_class.items():
        if document_class == "BANK_STATEMENT":
            check = (
                statement_check
                if statement_check is not None
                else statement_checker.check_statement(
                    classified_pages, required_months=statement_months
                )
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
            outcomes.append(_checker_outcome(check_result, classified_pages))

    fallback_page = next(
        (page for page in response_pages if page.needsReview),
        response_pages[0] if response_pages else None,
    )
    selected = (
        max(outcomes, key=lambda outcome: _STATUS_PRIORITY[outcome["fileStatus"]])
        if outcomes
        else {
            "fileStatus": "UNKNOWN",
            "missingPeriod": None,
            "pageAnchor": fallback_page.pageAnchor if fallback_page else None,
            "reason": _STATUS_REASONS["UNKNOWN"],
            "reviewHint": None,
            "signatureHintOnly": None,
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
        reviewHint=selected.get("reviewHint"),
        signatureHintOnly=selected.get("signatureHintOnly"),
        segments=extraction["segments"] if extraction else None,
    )


def _resolve_id_pair(analyses: list[dict], result: dict) -> bool:
    """Map the ID checker's zero-based sides only to an unambiguous pair of single-page files."""
    if len(analyses) != 2 or any(len(item["pages"]) != 1 for item in analyses):
        return False
    anchors = result.get("pageAnchor")
    validation = result.get("validation")
    if (result.get("status") != "VALID" or result.get("success") is not True
            or result.get("errors") or not isinstance(anchors, dict)
            or not isinstance(validation, dict) or validation.get("is_complete") is not True):
        return False
    sides = [anchors.get("front"), anchors.get("back")]
    if not all(isinstance(side, list) and len(side) == 1 and type(side[0]) is int for side in sides):
        return False
    if {side[0] for side in sides} != {0, 1}:
        return False
    for item in analyses:
        page = item["pages"][0]
        if page["documentClass"] == "UNKNOWN":
            page.update(documentClass="NATIONAL_ID", needsReview=False)
    return True


def _analyze_files(
    files: list[FileData],
    analyses: list[dict],
    statement_months: int = 3,
) -> list[OcrFileResult]:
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
        statement_checker.check_statement(
            statement_pages, required_months=statement_months
        )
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
    unknown_id_candidate_indices = [
        index
        for index, analysis in enumerate(normalized_analyses)
        if not analysis.get("error")
        and analysis["pages"]
        and all(
            page["documentClass"] in {"NATIONAL_ID", "UNKNOWN"}
            for page in analysis["pages"]
        )
        and any(page["documentClass"] == "UNKNOWN" for page in analysis["pages"])
    ]
    has_unknown_id_candidate = bool(unknown_id_candidate_indices)
    grouped_id_indices = (
        sorted(set(pure_id_indices) | set(unknown_id_candidate_indices))
        if has_unknown_id_candidate
        else pure_id_indices
    )

    grouped_id_result = None
    if len(grouped_id_indices) > 1 or (grouped_id_indices and has_unknown_id_candidate):
        try:
            grouped_id_result = check_id_card(
                [files[index].filePath for index in grouped_id_indices],
                include_ocr_text=False,
            )
            if has_unknown_id_candidate and grouped_id_result.get("status") == "VALID":
                candidates = [normalized_analyses[i] for i in grouped_id_indices]
                if not _resolve_id_pair(candidates, grouped_id_result):
                    # A global success cannot validate an unrelated or unmapped page.
                    grouped_id_result = {"status": "UNKNOWN"}
        except Exception as exc:
            grouped_id_result = {
                "status": "UNKNOWN",
                "reason": f"Không thể xử lý CCCD: {type(exc).__name__}",
            }

    return [
        _analyze_file(
            file,
            analysis,
            statement_check=statement_check,
            grouped_id_result=(
                grouped_id_result if index in grouped_id_indices else None
            ),
            statement_months=statement_months,
        )
        for index, (file, analysis) in enumerate(
            zip(files, normalized_analyses, strict=True)
        )
    ]


def _run_safe_batch(
    request_files: list[FileData],
    statement_months: int = 3,
) -> list[OcrFileResult]:
    """Chạy pre-check từng tệp; tuyệt đối không văng 500 với tệp mã hóa/hỏng/rỗng."""
    valid_files: list[FileData] = []
    valid_indices: list[int] = []
    results_map: dict[int, OcrFileResult] = {}

    for idx, f in enumerate(request_files):
        check = inspect_input_file(f.filePath, f.fileName)
        if not check["ok"]:
            digest = None
            review_pages = []
            if check["fileStatus"] == "BLURRY":
                # A readable but blurry input still needs provenance. Do not infer a class.
                try:
                    digest = sha256_of(Path(f.filePath))
                    review_pages = [
                        OcrPageResult(pageAnchor=n, documentClass="UNKNOWN", confidence=0.0,
                                      matchedKeywords=[], ocrUsed=False, needsReview=True)
                        for n in range(1, check.get("page_count", 1) + 1)
                    ]
                except OSError:
                    check = {"fileStatus": "CORRUPT", "reason": "Không đọc được tệp.",
                             "error": "FILE_READ_ERROR"}
            results_map[idx] = OcrFileResult(
                fileId=f.fileId,
                fileName=f.fileName,
                sha256=digest,
                fileStatus=check["fileStatus"],
                missingPeriod=None,
                pageAnchor=1 if check["fileStatus"] == "BLURRY" else None,
                reason=check["reason"],
                pages=review_pages,
                error=check.get("error"),
            )
        else:
            valid_indices.append(idx)
            valid_files.append(f)

    if valid_files:
        try:
            with ThreadPoolExecutor(max_workers=1) as executor:
                future = executor.submit(process_documents, valid_files)
                analyses = future.result(timeout=AI_BATCH_TIMEOUT_SECONDS)

            analyzed_results = _analyze_files(
                valid_files, analyses, statement_months=statement_months
            )
            for idx, res in zip(valid_indices, analyzed_results, strict=True):
                results_map[idx] = res
        except FuturesTimeout:
            for idx in valid_indices:
                f = request_files[idx]
                results_map[idx] = OcrFileResult(
                    fileId=f.fileId,
                    fileName=f.fileName,
                    sha256=None,
                    fileStatus="TIMEOUT",
                    missingPeriod=None,
                    pageAnchor=None,
                    reason=f"AI xử lý vượt quá {AI_BATCH_TIMEOUT_SECONDS:.0f}s — cần cán bộ kiểm tra thủ công.",
                    pages=[],
                    error="AI_TIMEOUT",
                )
        except Exception as exc:
            for idx in valid_indices:
                f = request_files[idx]
                results_map[idx] = OcrFileResult(
                    fileId=f.fileId,
                    fileName=f.fileName,
                    sha256=None,
                    fileStatus="CORRUPT",
                    missingPeriod=None,
                    pageAnchor=None,
                    reason=f"Lỗi xử lý toàn tệp: {type(exc).__name__}",
                    pages=[],
                    error=str(exc),
                )

    return [results_map[i] for i in range(len(request_files))]



@app.post("/api/ai/analyze", response_model=AnalyzeResponse)
async def analyze_dossier(request: AnalyzeRequest) -> AnalyzeResponse:
    if not request.files:
        raise HTTPException(status_code=400, detail="No files were provided")

    results = await run_in_threadpool(
        _run_safe_batch,
        request.files,
        request.statementMonths,
    )

    return AnalyzeResponse(
        applicationId=request.applicationId,
        dossierVersion=request.dossierVersion,
        results=results,
    )



@app.post("/api/ai/analyze-upload", response_model=AnalyzeResponse)
async def analyze_uploaded_files(
    applicationId: str = Form(...),
    dossierVersion: int = Form(...),
    statementMonths: int = Form(3),
    files: list[UploadFile] = File(...),
) -> AnalyzeResponse:
    if not files:
        raise HTTPException(status_code=400, detail="No files were provided")

    statement_months = max(1, min(24, int(statementMonths)))
    total_bytes = 0
    request_files: list[FileData] = []
    pre_results: dict[int, OcrFileResult] = {}

    with tempfile.TemporaryDirectory(prefix="retail-loan-ai-") as temp_dir:
        for index, upload in enumerate(files):
            file_name = Path(upload.filename or f"upload-{index + 1}").name
            suffix = Path(file_name).suffix.lower()
            if suffix not in SUPPORTED:
                pre_results[index] = OcrFileResult(
                    fileId=f"upload-{index + 1}",
                    fileName=file_name,
                    sha256=None,
                    fileStatus="UNSUPPORTED",
                    missingPeriod=None,
                    pageAnchor=None,
                    reason=f"Định dạng không hỗ trợ: {suffix or 'unknown'}.",
                    pages=[],
                    error="UNSUPPORTED_FILE_TYPE",
                )
                continue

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
                pre_results[index] = OcrFileResult(
                    fileId=f"upload-{index + 1}",
                    fileName=file_name,
                    sha256=None,
                    fileStatus="CORRUPT",
                    missingPeriod=None,
                    pageAnchor=None,
                    reason=f"Tệp rỗng (0 byte): {file_name}.",
                    pages=[],
                    error="EMPTY_FILE",
                )
                continue

            request_files.append(
                FileData(
                    fileId=f"upload-{index + 1}",
                    fileName=file_name,
                    filePath=str(destination),
                )
            )

        batch_results = (
            await run_in_threadpool(
                _run_safe_batch,
                request_files,
                statement_months,
            )
            if request_files
            else []
        )

    merged: list[OcrFileResult] = []
    batch_iter = iter(batch_results)
    for index in range(len(files)):
        merged.append(pre_results[index] if index in pre_results else next(batch_iter))

    return AnalyzeResponse(
        applicationId=applicationId,
        dossierVersion=dossierVersion,
        results=merged,
    )


if __name__ == "__main__":
    uvicorn.run("ai.classifier.app:app", host="0.0.0.0", port=8000, reload=True)
