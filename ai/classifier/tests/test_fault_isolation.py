import time
from pathlib import Path
from unittest.mock import patch
from fastapi.testclient import TestClient
import app as ai_app

client = TestClient(ai_app.app)

SAMPLE_PDF = Path(__file__).resolve().parent.parent / "sample" / "1.pdf"


def _post_one_pdf():
    content = SAMPLE_PDF.read_bytes()
    return client.post(
        "/api/ai/analyze-upload",
        data={"applicationId": "APP-FAULT", "dossierVersion": 1, "statementMonths": 3},
        files=[("files", ("1.pdf", content, "application/pdf"))],
    )


def test_ai_crash_returns_structured_result_not_500():
    """AI service raise exception -> API vẫn trả 200, fileStatus CORRUPT + error."""
    def boom(files):
        raise RuntimeError("AI service crashed")

    fake_check = {"ok": True, "fileStatus": "VALID", "reason": "", "error": None}
    with patch.object(ai_app, "inspect_input_file", return_value=fake_check), \
         patch.object(ai_app, "process_documents", side_effect=boom):
        resp = _post_one_pdf()

    assert resp.status_code == 200, f"Expected 200, got {resp.status_code}: {resp.text}"
    body = resp.json()
    assert body["results"]
    r0 = body["results"][0]
    assert r0["fileStatus"] == "CORRUPT"
    assert "AI service crashed" in (r0.get("error") or "")


def test_ai_timeout_returns_timeout_status(monkeypatch):
    """AI treo quá timeout -> API trả fileStatus TIMEOUT, không treo request."""
    monkeypatch.setattr(ai_app, "AI_BATCH_TIMEOUT_SECONDS", 0.5)

    def slow(files):
        time.sleep(2.0)
        return []

    fake_check = {"ok": True, "fileStatus": "VALID", "reason": "", "error": None}
    with patch.object(ai_app, "inspect_input_file", return_value=fake_check), \
         patch.object(ai_app, "process_documents", side_effect=slow):
        resp = _post_one_pdf()

    assert resp.status_code == 200, f"Expected 200, got {resp.status_code}: {resp.text}"
    body = resp.json()
    r0 = body["results"][0]
    assert r0["fileStatus"] == "TIMEOUT"
    assert r0.get("error") == "AI_TIMEOUT"