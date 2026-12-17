import asyncio
from io import BytesIO
import sys
from pathlib import Path

from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[3]))

from ai.classifier import app as analyzer_app
from ai.classifier import classifier as classifier_module
import fitz
from starlette.datastructures import UploadFile


def test_process_documents_classifies_each_page_and_keeps_unknown(tmp_path, monkeypatch):
    source = tmp_path / "dossier.pdf"
    source.write_bytes(b"sample")
    monkeypatch.setattr(
        classifier_module,
        "read_pages",
        lambda _path: iter([
            (1, "SAO KE TAI KHOAN SO DU DAU KY GHI CO", False),
            (2, "Thuc don nha hang", False),
        ]),
    )
    request_file = SimpleNamespace(
        fileId="file-1",
        fileName="dossier.pdf",
        filePath=str(source),
    )

    [result] = classifier_module.process_documents([request_file])

    assert result["pages"][0]["documentClass"] == "BANK_STATEMENT"
    assert result["pages"][1]["documentClass"] == "UNKNOWN"
    assert result["pages"][1]["needsReview"] is True
    assert result["pages"][0]["text"] == "SAO KE TAI KHOAN SO DU DAU KY GHI CO"
    assert result["error"] is None


def test_unknown_document_returns_normalized_backend_result(tmp_path, monkeypatch):
    source = tmp_path / "unknown.pdf"
    source.write_bytes(b"sample")
    monkeypatch.setattr(
        analyzer_app,
        "process_documents",
        lambda _files: [{
            "fileId": "file-1",
            "fileName": "unknown.pdf",
            "sha256": "abc123",
            "error": None,
            "pages": [{
                "pageAnchor": "not-a-page",
                "documentClass": "unexpected_document",
                "confidence": 0.0,
                "matchedKeywords": [],
                "ocrUsed": False,
                "needsReview": False,
                "text": "unrecognized content",
            }],
        }],
    )
    request = analyzer_app.AnalyzeRequest(
        applicationId="APP-1",
        dossierVersion=1,
        files=[{
            "fileId": "file-1",
            "fileName": "unknown.pdf",
            "filePath": str(source),
        }],
    )

    response = asyncio.run(analyzer_app.analyze_dossier(request))
    result = response.results[0]

    assert response.applicationId == "APP-1"
    assert result.model_dump() == {
        "fileId": "file-1",
        "fileName": "unknown.pdf",
        "sha256": "abc123",
        "fileStatus": "UNKNOWN",
        "missingPeriod": None,
        "pageAnchor": 1,
        "reason": "Không nhận diện được tài liệu; cần rà soát thủ công.",
        "pages": [{
            "pageAnchor": 1,
            "documentClass": "UNKNOWN",
            "confidence": 0.0,
            "matchedKeywords": [],
            "ocrUsed": False,
            "needsReview": True,
        }],
        "error": None,
    }


def test_all_checker_modules_are_called_and_share_file_result_schema(
    tmp_path, monkeypatch
):
    source = tmp_path / "dossier.pdf"
    source.write_bytes(b"sample")
    pages = [
        {
            "pageAnchor": index,
            "documentClass": document_class,
            "confidence": 0.9,
            "matchedKeywords": ["keyword"],
            "ocrUsed": False,
            "needsReview": False,
            "text": "recognized document content",
        }
        for index, document_class in enumerate(
            [
                "NATIONAL_ID",
                "LABOR_CONTRACT",
                "BANK_STATEMENT",
                "LOAN_APPLICATION",
            ],
            start=1,
        )
    ]
    calls = {"statement": 0, "contract": 0, "id": 0}
    monkeypatch.setattr(
        analyzer_app,
        "process_documents",
        lambda _files: [{
            "fileId": "file-1",
            "fileName": "dossier.pdf",
            "sha256": "abc123",
            "error": None,
            "pages": pages,
        }],
    )

    def check_statement(_pages):
        calls["statement"] += 1
        return {
            "status": "PERIOD_GAP",
            "missing_months": ["08/2026"],
            "page_anchor": 3,
            "details": "Thiếu kỳ sao kê 08/2026.",
        }

    def check_contract(_pages):
        calls["contract"] += 1
        return {
            "status": "MISSING_SIGNATURE",
            "page_anchor": 4,
            "details": "Thiếu chữ ký.",
        }

    def check_id(_path, _classifier_result, include_ocr_text):
        assert include_ocr_text is False
        calls["id"] += 1
        return {
            "status": "MISSING_BACK_SIDE",
            "pageAnchor": "2",
            "details": "Thiếu mặt sau CCCD.",
        }

    monkeypatch.setattr(
        analyzer_app.statement_checker, "check_statement", check_statement
    )
    monkeypatch.setattr(
        analyzer_app.statement_checker, "check_contract", check_contract
    )
    monkeypatch.setattr(analyzer_app, "process_from_classifier_result", check_id)
    request = analyzer_app.AnalyzeRequest(
        applicationId="APP-1",
        dossierVersion=1,
        files=[{
            "fileId": "file-1",
            "fileName": "dossier.pdf",
            "filePath": str(source),
        }],
    )

    response = asyncio.run(analyzer_app.analyze_dossier(request))
    result = response.results[0]

    assert calls == {"statement": 1, "contract": 2, "id": 1}
    assert result.fileStatus == "MISSING_BACK_SIDE"
    assert result.missingPeriod == "08/2026"
    assert result.pageAnchor == 2
    assert result.reason == "Thiếu mặt sau CCCD."
    assert len(result.pages) == 4
    assert set(result.model_dump()) == {
        "fileId",
        "fileName",
        "sha256",
        "fileStatus",
        "missingPeriod",
        "pageAnchor",
        "reason",
        "pages",
        "error",
    }


def test_request_accepts_backend_file_path_and_legacy_storage_path():
    common = {"fileId": "file-1", "fileName": "id.pdf"}

    request_with_backend_path = analyzer_app.FileData(
        **common, filePath="D:\\uploads\\id.pdf"
    )
    request_with_legacy_path = analyzer_app.FileData(
        **common, storagePath="D:\\uploads\\id.pdf"
    )

    assert request_with_backend_path.filePath == request_with_legacy_path.filePath


def test_upload_endpoint_classifies_by_contents_not_filename():
    document = fitz.open()
    page = document.new_page()
    page.insert_text(
        (50, 50),
        "SAO KE TAI KHOAN SO DU DAU KY GHI CO LUONG",
    )
    pdf_bytes = document.tobytes()
    document.close()
    upload = UploadFile(
        filename="scan_001.pdf",
        file=BytesIO(pdf_bytes),
    )

    response = asyncio.run(
        analyzer_app.analyze_uploaded_files(
            "APP-1",
            1,
            [upload],
        )
    )

    assert response.results[0].fileName == "scan_001.pdf"
    assert response.results[0].pages[0].documentClass == "BANK_STATEMENT"
    assert response.results[0].fileStatus == "PERIOD_GAP"
    assert response.results[0].error is None


def test_invalid_checker_values_are_normalized_to_unknown(monkeypatch):
    file = analyzer_app.FileData(
        fileId="file-1",
        fileName="scan.pdf",
        filePath="D:\\uploads\\scan.pdf",
    )
    analysis = {
        "error": None,
        "sha256": "abc123",
        "pages": [{
            "pageAnchor": "not-a-page",
            "documentClass": "bank_statement",
            "confidence": 0.9,
            "matchedKeywords": [],
            "ocrUsed": False,
            "needsReview": False,
        }],
    }
    monkeypatch.setattr(
        analyzer_app.statement_checker,
        "check_statement",
        lambda _pages: {
            "status": "UNSUPPORTED_STATUS",
            "page_anchor": "page_end",
        },
    )

    [result] = analyzer_app._analyze_files([file], [analysis])

    assert result.fileStatus == "UNKNOWN"
    assert result.pageAnchor == 1
    assert result.reason == "Không nhận diện được tài liệu; cần rà soát thủ công."
    assert result.pages[0].documentClass == "BANK_STATEMENT"
    assert result.pages[0].needsReview is False


def test_separate_national_id_files_are_checked_as_one_card(monkeypatch):
    files = [
        analyzer_app.FileData(
            fileId=f"file-{index}",
            fileName=f"scan_{index}.jpg",
            filePath=f"D:\\uploads\\scan_{index}.jpg",
        )
        for index in (1, 2)
    ]
    analyses = [
        {
            "error": None,
            "sha256": f"hash-{index}",
            "pages": [{
                "pageAnchor": 1,
                "documentClass": "NATIONAL_ID",
                "confidence": 0.9,
                "matchedKeywords": ["cccd"],
                "ocrUsed": True,
                "needsReview": False,
                "text": "CCCD",
            }],
        }
        for index in (1, 2)
    ]
    calls = []

    def check_group(paths, include_ocr_text):
        calls.append((paths, include_ocr_text))
        return {"status": "VALID"}

    monkeypatch.setattr(analyzer_app, "check_id_card", check_group)
    results = analyzer_app._analyze_files(files, analyses)

    assert calls == [
        ([file.filePath for file in files], False)
    ]
    assert [result.fileStatus for result in results] == ["VALID", "VALID"]


def test_unknown_image_is_promoted_when_id_checker_detects_back_side(monkeypatch):
    files = [
        analyzer_app.FileData(
            fileId="front",
            fileName="cccd_front.jpg",
            filePath="D:\\uploads\\cccd_front.jpg",
        ),
        analyzer_app.FileData(
            fileId="back",
            fileName="tin2.jpg",
            filePath="D:\\uploads\\tin2.jpg",
        ),
    ]
    analyses = [
        {
            "error": None,
            "sha256": "front-hash",
            "pages": [{
                "pageAnchor": 1,
                "documentClass": "NATIONAL_ID",
                "confidence": 0.9,
                "matchedKeywords": ["cccd"],
                "ocrUsed": True,
                "needsReview": False,
            }],
        },
        {
            "error": None,
            "sha256": "back-hash",
            "pages": [{
                "pageAnchor": 1,
                "documentClass": "UNKNOWN",
                "confidence": 0.0,
                "matchedKeywords": [],
                "ocrUsed": True,
                "needsReview": True,
            }],
        },
    ]
    calls = []

    def check_group(paths, include_ocr_text):
        calls.append((paths, include_ocr_text))
        return {
            "status": "VALID",
            "pageAnchor": {"front": [0], "back": [1]},
        }

    monkeypatch.setattr(analyzer_app, "check_id_card", check_group)

    results = analyzer_app._analyze_files(files, analyses)

    assert calls == [
        ([file.filePath for file in files], False)
    ]
    assert [result.pages[0].documentClass for result in results] == [
        "NATIONAL_ID",
        "NATIONAL_ID",
    ]
    assert [result.pages[0].needsReview for result in results] == [False, False]
    assert [result.fileStatus for result in results] == ["VALID", "VALID"]


def test_unknown_id_images_are_checked_as_a_group_without_classifier_hits(monkeypatch):
    files = [
        analyzer_app.FileData(
            fileId=side,
            fileName=f"{side}.jpg",
            filePath=f"D:\\uploads\\{side}.jpg",
        )
        for side in ("front", "back")
    ]
    analyses = [
        {
            "error": None,
            "sha256": f"{side}-hash",
            "pages": [{
                "pageAnchor": 1,
                "documentClass": "UNKNOWN",
                "confidence": 0.0,
                "matchedKeywords": [],
                "ocrUsed": True,
                "needsReview": True,
            }],
        }
        for side in ("front", "back")
    ]
    calls = []

    def check_group(paths, include_ocr_text):
        calls.append((paths, include_ocr_text))
        return {
            "status": "VALID",
            "pageAnchor": {"front": [0], "back": [1]},
        }

    monkeypatch.setattr(analyzer_app, "check_id_card", check_group)

    results = analyzer_app._analyze_files(files, analyses)

    assert calls == [([file.filePath for file in files], False)]
    assert [result.pages[0].documentClass for result in results] == [
        "NATIONAL_ID",
        "NATIONAL_ID",
    ]
    assert [result.fileStatus for result in results] == ["VALID", "VALID"]


def test_statement_periods_are_checked_across_separate_files():
    files = [
        analyzer_app.FileData(
            fileId=f"file-{index}",
            fileName=f"scan_{index}.pdf",
            filePath=f"D:\\uploads\\scan_{index}.pdf",
        )
        for index in range(1, 4)
    ]
    analyses = [
        {
            "error": None,
            "sha256": f"hash-{index}",
            "pages": [{
                "pageAnchor": 1,
                "documentClass": "BANK_STATEMENT",
                "confidence": 0.9,
                "matchedKeywords": ["sao ke"],
                "ocrUsed": False,
                "needsReview": False,
                "text": f"Sao ke tai khoan thang {month}/2026",
            }],
        }
        for index, month in enumerate((8, 9, 10), start=1)
    ]

    results = analyzer_app._analyze_files(files, analyses)

    assert [result.fileStatus for result in results] == ["VALID"] * 3
