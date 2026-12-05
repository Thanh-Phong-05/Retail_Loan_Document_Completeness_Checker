"""Evaluate page-level document classification against manually labeled pages."""
import argparse
import csv
import json
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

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


def evaluate_dataset(
    folder: Path,
    labels_csv: Path,
    min_macro_f1: float = 0.90,
) -> dict:
    config = load_config()
    labels = _read_labels(labels_csv)
    cache = {}
    records = []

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
    return {
        "generatedAt": datetime.now(timezone.utc).isoformat(),
        "evaluation": "page-level document classification",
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
            "and the test set is independent of keyword/threshold tuning."
        ],
    }


def write_reports(
    report: dict,
    report_json: Path | None = None,
    predictions_csv: Path | None = None,
) -> None:
    if report_json:
        report_json.parent.mkdir(parents=True, exist_ok=True)
        report_json.write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )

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
        description="Evaluate page-level document classification against labels.csv"
    )
    parser.add_argument("folder", type=Path, help="Folder containing evaluation files")
    parser.add_argument("labels_csv", type=Path, help="Manually verified labels CSV")
    parser.add_argument(
        "--report-json",
        type=Path,
        help="Write metrics, confusion matrix, and errors to a JSON report",
    )
    parser.add_argument(
        "--predictions-csv",
        type=Path,
        help="Write per-page expected/predicted labels to a CSV file",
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

    report = evaluate_dataset(args.folder, args.labels_csv, args.min_macro_f1)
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
    print("\nMisclassified pages:")
    if report["misclassifications"]:
        for row in report["misclassifications"]:
            print(
                f"  {row['file']} page {row['page']}: "
                f"expected={row['expected']} | predicted={row['predicted']}"
            )
    else:
        print("  None")

    write_reports(report, args.report_json, args.predictions_csv)
    if args.report_json:
        print(f"\nJSON report: {args.report_json}")
    if args.predictions_csv:
        print(f"Predictions CSV: {args.predictions_csv}")
    return 0 if metrics["targetMet"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
