import json
import math
import statistics
from datetime import datetime, timezone
from pathlib import Path


def calculate_metrics(durations):
    """Calculate response-time statistics in seconds."""

    if not durations:
        return {
            "count": 0,
            "average_seconds": 0,
            "p95_seconds": 0,
            "min_seconds": 0,
            "max_seconds": 0,
        }

    values = sorted(durations)
    p95_index = max(0, math.ceil(0.95 * len(values)) - 1)

    return {
        "count": len(values),
        "average_seconds": round(statistics.mean(values), 3),
        "p95_seconds": round(values[p95_index], 3),
        "min_seconds": round(min(values), 3),
        "max_seconds": round(max(values), 3),
    }


def calculate_error_rate(total, failed):
    if total == 0:
        return 0.0

    return round(failed / total * 100, 2)


def save_json_report(data, output_path):
    """Save test results as a JSON report."""

    output_path = Path(output_path)
    output_path.parent.mkdir(parents=True, exist_ok=True)

    report = {
        **data,
        "generated_at": datetime.now(timezone.utc).isoformat(),
    }

    with output_path.open("w", encoding="utf-8") as file:
        json.dump(report, file, indent=4, ensure_ascii=False)
