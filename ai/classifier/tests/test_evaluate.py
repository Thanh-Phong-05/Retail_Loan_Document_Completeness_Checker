import csv
import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).parent.parent))
import evaluate


def test_evaluate_dataset_reports_metrics_confusion_and_errors(
    tmp_path, monkeypatch
):
    folder = tmp_path / "documents"
    folder.mkdir()
    labels = tmp_path / "labels.csv"
    labels.write_text(
        "file,page,label\n"
        "national_id.pdf,1,NATIONAL_ID\n"
        "labor_contract.pdf,1,LABOR_CONTRACT\n"
        "statement.pdf,1,BANK_STATEMENT\n"
        "loan_application.pdf,1,LOAN_APPLICATION\n"
        "unrelated.pdf,1,UNKNOWN\n",
        encoding="utf-8",
    )

    def fake_classify_file(path, _config):
        predictions = {
            "national_id.pdf": "NATIONAL_ID",
            "labor_contract.pdf": "LABOR_CONTRACT",
            "statement.pdf": "UNKNOWN",
            "loan_application.pdf": "LOAN_APPLICATION",
            "unrelated.pdf": "LOAN_APPLICATION",
        }
        return {
            "pages": [{
                "pageAnchor": 1,
                "documentClass": predictions[path.name],
                "confidence": 0.9,
                "matchedKeywords": ["sample"],
                "ocrUsed": True,
            }],
            "error": None,
        }

    monkeypatch.setattr(evaluate, "classify_file", fake_classify_file)

    report = evaluate.evaluate_dataset(folder, labels, min_macro_f1=0.90)
    report_path = tmp_path / "out" / "report.json"
    predictions_path = tmp_path / "out" / "predictions.csv"
    evaluate.write_reports(report, report_path, predictions_path)

    assert report["dataset"]["labeledPages"] == 5
    assert report["metrics"]["macroF1"] == 0.6667
    assert report["metrics"]["targetMet"] is False
    assert report["confusionMatrix"]["BANK_STATEMENT"]["UNKNOWN"] == 1
    assert report["confusionMatrix"]["UNKNOWN"]["LOAN_APPLICATION"] == 1
    assert len(report["misclassifications"]) == 2
    saved_report = json.loads(report_path.read_text(encoding="utf-8"))
    assert saved_report["metrics"] == report["metrics"]
    with predictions_path.open(encoding="utf-8-sig", newline="") as source:
        rows = list(csv.DictReader(source))
    assert rows[2]["expected"] == "BANK_STATEMENT"
    assert rows[2]["predicted"] == "UNKNOWN"
    assert rows[2]["correct"] == "False"


def test_labels_reject_duplicate_file_page_pair(tmp_path):
    labels = tmp_path / "labels.csv"
    labels.write_text(
        "file,page,label\n"
        "scan.pdf,1,NATIONAL_ID\n"
        "scan.pdf,1,BANK_STATEMENT\n",
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="Duplicate file/page"):
        evaluate._read_labels(labels)


def test_labels_reject_unknown_document_class(tmp_path):
    labels = tmp_path / "labels.csv"
    labels.write_text(
        "file,page,label\n"
        "scan.pdf,1,NOT_A_CLASS\n",
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="Unsupported label"):
        evaluate._read_labels(labels)


def test_labels_require_every_document_class(tmp_path):
    labels = tmp_path / "labels.csv"
    labels.write_text(
        "file,page,label\n"
        "scan.pdf,1,NATIONAL_ID\n",
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="each document class"):
        evaluate._read_labels(labels)
