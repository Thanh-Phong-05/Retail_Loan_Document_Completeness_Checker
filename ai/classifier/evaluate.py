"""Evaluate page-level document classification and optional field-level raw AI vs human-corrected metrics."""
from __future__ import annotations

import argparse
import csv
import json
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from classifier import classify_file, load_config

DOCUMENT_CLASSES = [
    "NATIONAL_ID",
    "LABOR_CONTRACT",
    "BANK_STATEMENT",
    "LOAN_APPLICATION",
]
EVALUATION_LABELS = DOCUMENT_CLASSES + ["UNKNOWN"]
PREDICTION_LABELS = EVALUATION_LABELS + ["MISSING"]


def _read_labels(labels_csv: Path) -> list[dict]:
    with labels_csv.open(encoding="utf-8-sig", newline="") as source:
        reader = csv.DictReader(source)
        required = {"file", "page", "label"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ValueError("labels.csv must contain file,page,label columns")

        rows = []
        seen = set()
        for line_number, row in enumerate(reader, start=2):
            file_name = (row.get("file") or "").strip()
            label = (row.get("label") or "").strip().upper()
            try:
                page = int(row.get("page") or "")
            except ValueError as exc:
                raise ValueError(
                    f"Invalid page number on labels.csv line {line_number}"
                ) from exc

            if not file_name or page < 1:
                raise ValueError(
                    f"File and positive page number are required on line {line_number}"
                )
            if label not in EVALUATION_LABELS:
                raise ValueError(
                    f"Unsupported label '{label}' on line {line_number}; "
                    f"expected one of: {', '.join(EVALUATION_LABELS)}"
                )

            key = (file_name, page)
            if key in seen:
                raise ValueError(
                    f"Duplicate file/page label on labels.csv line {line_number}"
                )
            seen.add(key)
            rows.append({"file": file_name, "page": page, "label": label})

    if not rows:
        raise ValueError("labels.csv contains no labeled pages")
    present_classes = {row["label"] for row in rows}
    missing_classes = set(DOCUMENT_CLASSES) - present_classes
    if missing_classes:
        raise ValueError(
            "labels.csv must contain at least one page for each document class; "
            f"missing: {', '.join(sorted(missing_classes))}"
        )
    return rows


def _calculate_metrics(records: list[dict]) -> tuple[dict, float, dict]:
    counts = Counter((row["expected"], row["predicted"]) for row in records)
    per_class = {}
    f1_values = []

    for label in EVALUATION_LABELS:
        true_positive = counts[(label, label)]
        false_positive = sum(
            count
            for (expected, predicted), count in counts.items()
            if predicted == label and expected != label
        )
        false_negative = sum(
            count
            for (expected, predicted), count in counts.items()
            if expected == label and predicted != label
        )
        support = true_positive + false_negative
        precision = (
            true_positive / (true_positive + false_positive)
            if true_positive + false_positive
            else 0.0
        )
        recall = true_positive / support if support else 0.0
        f1 = (
            2 * precision * recall / (precision + recall)
            if precision + recall
            else 0.0
        )

        per_class[label] = {
            "precision": round(precision, 4),
            "recall": round(recall, 4),
            "f1": round(f1, 4),
            "support": support,
        }
        if label in DOCUMENT_CLASSES and support:
            f1_values.append(f1)

    macro_f1 = sum(f1_values) / len(f1_values) if f1_values else 0.0
    confusion_matrix = {
        expected: {
            predicted: counts[(expected, predicted)]
            for predicted in PREDICTION_LABELS
        }
        for expected in EVALUATION_LABELS
    }
    return per_class, macro_f1, confusion_matrix


def _load_field_records(path: Path) -> list[dict]:
    """Load JSON list of {'id': ..., 'fields': {...}} records."""
    payload = json.loads(path.read_text(encoding="utf-8"))
    if isinstance(payload, dict) and isinstance(payload.get("records"), list):
        return payload["records"]
    if isinstance(payload, list):
        return payload
    raise ValueError(f"Unsupported field evaluation JSON format in {path}")


def evaluate_field_extraction(
    predictions: list[dict],
    ground_truth: list[dict],
    human_corrected: list[dict] | None = None,
) -> dict[str, Any]:
    """Evaluate raw AI accuracy, coverage, selective accuracy, and human-corrected score."""
    gt_by_id = {str(row["id"]): dict(row.get("fields") or {}) for row in ground_truth}
    pred_by_id = {str(row["id"]): dict(row.get("fields") or {}) for row in predictions}
    human_by_id = (
        {str(row["id"]): dict(row.get("fields") or {}) for row in human_corrected}
        if human_corrected
        else {}
    )

    per_field_stats: dict[str, dict[str, int]] = {}
    total_fields = 0
    total_answered = 0
    total_raw_correct = 0
    total_human_correct = 0

    for doc_id, gt_fields in gt_by_id.items():
        ai_fields = pred_by_id.get(doc_id, {})
        h_fields = human_by_id.get(doc_id, {})

        for field_name, expected in gt_fields.items():
            stats = per_field_stats.setdefault(
                field_name,
                {"total": 0, "answered": 0, "raw_correct": 0, "human_correct": 0},
            )
            total_fields += 1
            stats["total"] += 1

            expected_norm = "" if expected is None else str(expected).strip()
            ai_val = ai_fields.get(field_name)
            ai_norm = "" if ai_val is None else str(ai_val).strip()

            if ai_norm != "":
                total_answered += 1
                stats["answered"] += 1
                if ai_norm == expected_norm:
                    total_raw_correct += 1
                    stats["raw_correct"] += 1

            if human_corrected is not None:
                h_val = h_fields.get(field_name)
                h_norm = "" if h_val is None else str(h_val).strip()
                if h_norm == expected_norm:
                    total_human_correct += 1
                    stats["human_correct"] += 1

    per_field_report: dict[str, dict[str, Any]] = {}
    for field_name, stats in sorted(per_field_stats.items()):
        total = stats["total"] or 1
        answered = stats["answered"]
        per_field_report[field_name] = {
            "total": stats["total"],
            "answered": answered,
            "abstained": stats["total"] - answered,
            "coverage": round(answered / total, 4),
            "rawAccuracy": round(stats["raw_correct"] / total, 4),
            "selectiveAccuracy": (
                round(stats["raw_correct"] / answered, 4) if answered else 0.0
            ),
            "humanCorrectedAccuracy": (
                round(stats["human_correct"] / total, 4)
                if human_corrected is not None
                else None
            ),
        }

    return {
        "documentCount": len(gt_by_id),
        "totalFields": total_fields,
        "answeredFields": total_answered,
        "abstainedFields": total_fields - total_answered,
        "coverage": round(total_answered / total_fields, 4) if total_fields else 0.0,
        "rawModelScore": (
            round(total_raw_correct / total_fields, 4) if total_fields else 0.0
        ),
        "selectiveAccuracy": (
            round(total_raw_correct / total_answered, 4) if total_answered else 0.0
        ),
        "humanCorrectedScore": (
            round(total_human_correct / total_fields, 4)
            if (human_corrected is not None and total_fields)
            else None
        ),
        "perField": per_field_report,
    }


def render_markdown_report(report: dict[str, Any]) -> str:
    """Render a standalone Markdown evaluation report separated from human-edited records."""
    metrics = report["metrics"]
    dataset = report["dataset"]
    lines = [
        "# Independent AI / OCR Evaluation Report",
        "",
        f"- **Generated At:** `{report['generatedAt']}`",
        f"- **Dataset Folder:** `{dataset['folder']}`",
        f"- **Labels File:** `{dataset['labelsFile']}`",
        f"- **Files Evaluated:** {dataset['fileCount']}",
        f"- **Labeled Pages:** {dataset['labeledPages']}",
        f"- **Raw Macro F1:** `{metrics['macroF1']:.4f}` "
        f"(target >= `{report['thresholds']['targetMacroF1']:.2f}` -> "
        f"**{'PASS' if metrics['targetMet'] else 'FAIL'}**)",
        "",
        "## Page-Level Classification Metrics (Raw Model Score)",
        "",
        "| Class | Precision | Recall | F1 | Support |",
        "| :--- | :---: | :---: | :---: | :---: |",
    ]
    for label, stats in metrics["perClass"].items():
        if stats["support"] == 0:
            continue
        lines.append(
            f"| {label} | {stats['precision']:.4f} | {stats['recall']:.4f} | "
            f"{stats['f1']:.4f} | {stats['support']} |"
        )

    field_eval = report.get("fieldEvaluation")
    if field_eval:
        lines.extend([
            "",
            "## Field-Level Evaluation (Raw AI vs Human Corrected)",
            "",
            f"- **Documents:** {field_eval['documentCount']}",
            f"- **Total Fields:** {field_eval['totalFields']}",
            f"- **Coverage (Answered / Total):** `{field_eval['coverage']:.4f}`",
            f"- **Raw Model Score:** `{field_eval['rawModelScore']:.4f}`",
            f"- **Selective Accuracy (Correct / Answered):** `{field_eval['selectiveAccuracy']:.4f}`",
            f"- **Human Corrected Score:** `{field_eval['humanCorrectedScore']}`",
            "",
            "| Field | Total | Answered | Coverage | Raw Accuracy | Selective Acc | Human Corrected |",
            "| :--- | :---: | :---: | :---: | :---: | :---: | :---: |",
        ])
        for field_name, stats in field_eval["perField"].items():
            human_val = (
                "N/A"
                if stats["humanCorrectedAccuracy"] is None
                else f"{stats['humanCorrectedAccuracy']:.4f}"
            )
            lines.append(
                f"| {field_name} | {stats['total']} | {stats['answered']} | "
                f"{stats['coverage']:.4f} | {stats['rawAccuracy']:.4f} | "
                f"{stats['selectiveAccuracy']:.4f} | {human_val} |"
            )

    misclassifications = report.get("misclassifications") or []
    lines.extend(["", "## Misclassified Pages", ""])
    if misclassifications:
        for row in misclassifications:
            lines.append(
                f"- `{row['file']}` page {row['page']}: "
                f"expected=`{row['expected']}`, predicted=`{row['predicted']}`"
            )
    else:
        lines.append("- None")

    return "\n".join(lines) + "\n"


def evaluate_dataset(
    folder: Path,
    labels_csv: Path,
    min_macro_f1: float = 0.90,
    field_evaluation: dict[str, Any] | None = None,
) -> dict[str, Any]:
    config = load_config()
    labels = _read_labels(labels_csv)
    cache: dict[str, dict[str, Any]] = {}
    records: list[dict[str, Any]] = []

    for label in labels:
        file_name = label["file"]
        if file_name not in cache:
            cache[file_name] = classify_file(folder / file_name, config)
        result = cache[file_name]
        pages = {page["pageAnchor"]: page for page in result["pages"]}
        prediction = pages.get(label["page"])

        records.append({
            "file": file_name,
            "page": label["page"],
            "expected": label["label"],
            "predicted": (
                prediction["documentClass"] if prediction else "MISSING"
            ),
            "confidence": prediction.get("confidence") if prediction else None,
            "matchedKeywords": (
                prediction.get("matchedKeywords", []) if prediction else []
            ),
            "ocrUsed": prediction.get("ocrUsed") if prediction else None,
            "fileError": result.get("error"),
        })

    per_class, macro_f1, confusion_matrix = _calculate_metrics(records)
    threshold_met = macro_f1 >= min_macro_f1
    report: dict[str, Any] = {
        "generatedAt": datetime.now(timezone.utc).isoformat(),
        "evaluation": "page-level document classification + optional field raw evaluation",
        "scoreBasis": "raw_model_output_before_human_edit",
        "dataset": {
            "folder": str(folder),
            "labelsFile": str(labels_csv),
            "fileCount": len(cache),
            "labeledPages": len(labels),
        },
        "thresholds": {
            "minScore": config["min_score"],
            "minMargin": config["min_margin"],
            "targetMacroF1": min_macro_f1,
        },
        "metrics": {
            "precisionRecallF1Averaging": (
                "per-class; Macro F1 averages the four required document classes. "
                "UNKNOWN is reported separately."
            ),
            "macroF1": round(macro_f1, 4),
            "targetMet": threshold_met,
            "perClass": per_class,
        },
        "confusionMatrix": confusion_matrix,
        "predictions": records,
        "misclassifications": [
            row for row in records if row["expected"] != row["predicted"]
        ],
        "limitations": [
            f"This run covers {len(labels)} labeled pages from {len(cache)} file(s); "
            "verify that the set is representative before using its score as "
            "real-world evidence.",
            "Metrics are only representative when labels are manually verified "
            "and the test set is independent of keyword/threshold tuning.",
        ],
    }
    if field_evaluation is not None:
        report["fieldEvaluation"] = field_evaluation
    return report


def write_reports(
    report: dict[str, Any],
    report_json: Path | None = None,
    predictions_csv: Path | None = None,
    report_md: Path | None = None,
) -> None:
    if report_json:
        report_json.parent.mkdir(parents=True, exist_ok=True)
        report_json.write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )

    if report_md:
        report_md.parent.mkdir(parents=True, exist_ok=True)
        report_md.write_text(render_markdown_report(report), encoding="utf-8")

    if predictions_csv:
        predictions_csv.parent.mkdir(parents=True, exist_ok=True)
        fields = [
            "file",
            "page",
            "expected",
            "predicted",
            "correct",
            "confidence",
            "matchedKeywords",
            "ocrUsed",
            "fileError",
        ]
        with predictions_csv.open(
            "w", encoding="utf-8-sig", newline=""
        ) as output:
            writer = csv.DictWriter(output, fieldnames=fields)
            writer.writeheader()
            for row in report["predictions"]:
                writer.writerow({
                    **row,
                    "correct": row["expected"] == row["predicted"],
                    "matchedKeywords": " | ".join(row["matchedKeywords"]),
                })


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Evaluate page-level classification and optional field extraction metrics"
    )
    parser.add_argument("folder", type=Path, help="Folder containing evaluation files")
    parser.add_argument("labels_csv", type=Path, help="Manually verified labels CSV")
    parser.add_argument(
        "--report-json",
        type=Path,
        help="Write metrics, confusion matrix, and errors to a JSON report",
    )
    parser.add_argument(
        "--report-md",
        type=Path,
        help="Write a Markdown evaluation report",
    )
    parser.add_argument(
        "--predictions-csv",
        type=Path,
        help="Write per-page expected/predicted labels to a CSV file",
    )
    parser.add_argument(
        "--field-gt-json",
        type=Path,
        help="Optional JSON ground truth for field-level evaluation",
    )
    parser.add_argument(
        "--field-pred-json",
        type=Path,
        help="Optional JSON raw AI predictions for field-level evaluation",
    )
    parser.add_argument(
        "--field-human-json",
        type=Path,
        help="Optional JSON human-corrected fields (reported separately from raw AI score)",
    )
    parser.add_argument(
        "--min-macro-f1",
        type=float,
        default=0.90,
        help="Required Macro F1 target (default: 0.90)",
    )
    args = parser.parse_args(argv)
    if not 0.0 <= args.min_macro_f1 <= 1.0:
        parser.error("--min-macro-f1 must be between 0 and 1")

    field_eval = None
    if args.field_gt_json or args.field_pred_json:
        if not (args.field_gt_json and args.field_pred_json):
            parser.error(
                "Both --field-gt-json and --field-pred-json are required for field evaluation"
            )
        gt_records = _load_field_records(args.field_gt_json)
        pred_records = _load_field_records(args.field_pred_json)
        human_records = (
            _load_field_records(args.field_human_json)
            if args.field_human_json
            else None
        )
        field_eval = evaluate_field_extraction(
            predictions=pred_records,
            ground_truth=gt_records,
            human_corrected=human_records,
        )

    report = evaluate_dataset(
        args.folder,
        args.labels_csv,
        args.min_macro_f1,
        field_evaluation=field_eval,
    )
    print(f"{'class':18} {'Precision':>10} {'Recall':>8} {'F1':>8} {'n':>5}")
    for label, metrics in report["metrics"]["perClass"].items():
        if metrics["support"] == 0:
            continue
        print(
            f"{label:18} {metrics['precision']:10.2f} "
            f"{metrics['recall']:8.2f} {metrics['f1']:8.2f} "
            f"{metrics['support']:5}"
        )

    metrics = report["metrics"]
    result_label = "PASS" if metrics["targetMet"] else "FAIL"
    print(
        f"\nMacro F1 = {metrics['macroF1']:.3f} "
        f"(target >= {args.min_macro_f1:.2f}): {result_label}"
    )

    if field_eval:
        print(
            f"Field Raw Score = {field_eval['rawModelScore']:.4f} | "
            f"Coverage = {field_eval['coverage']:.4f} | "
            f"Selective Acc = {field_eval['selectiveAccuracy']:.4f}"
        )
        if field_eval["humanCorrectedScore"] is not None:
            print(
                f"Human Corrected Score = {field_eval['humanCorrectedScore']:.4f}"
            )

    print("\nMisclassified pages:")
    if report["misclassifications"]:
        for row in report["misclassifications"]:
            print(
                f"  {row['file']} page {row['page']}: "
                f"expected={row['expected']} | predicted={row['predicted']}"
            )
    else:
        print("  None")

    write_reports(report, args.report_json, args.predictions_csv, args.report_md)
    if args.report_json:
        print(f"\nJSON report: {args.report_json}")
    if args.report_md:
        print(f"Markdown report: {args.report_md}")
    if args.predictions_csv:
        print(f"Predictions CSV: {args.predictions_csv}")
    return 0 if metrics["targetMet"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
