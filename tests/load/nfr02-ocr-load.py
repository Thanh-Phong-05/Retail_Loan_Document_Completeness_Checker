import os
import sys
import time
import uuid
import requests

from pathlib import Path
from concurrent.futures import ThreadPoolExecutor, as_completed

# Allow importing performance_metrics.py from this directory.
sys.path.insert(0, str(Path(__file__).resolve().parent))

from performance_metrics import (
    calculate_metrics,
    calculate_error_rate,
    save_json_report,
)


# --------------------------------------------------
# CONFIGURATION
# --------------------------------------------------

PROJECT_ROOT = Path(__file__).resolve().parents[2]

DATASET_DIR = (
    PROJECT_ROOT
    / "docs"
    / "test-dataset"
    / "Dataset_Bo1_Chuan"
)

OCR_URL = os.getenv(
    "OCR_URL",
    "http://127.0.0.1:8000/api/ai/analyze"
)

TOTAL_PAGES = 9
TARGET_SECONDS_PER_PAGE = 3.0

SEQUENTIAL_REQUESTS = 5
CONCURRENT_ROUNDS = 3

REQUEST_TIMEOUT = 300

RESULT_FILE = (
    PROJECT_ROOT
    / "tests"
    / "load"
    / "results"
    / "nfr02-results.json"
)


# --------------------------------------------------
# DATASET
# --------------------------------------------------

def load_dataset():
    """Load the four PDF files used in NFR-02."""

    if not DATASET_DIR.exists():
        raise FileNotFoundError(
            f"Dataset directory not found: {DATASET_DIR}"
        )

    files = sorted(DATASET_DIR.glob("*.pdf"))

    if len(files) != 4:
        raise ValueError(
            f"Expected 4 PDF files, found {len(files)}"
        )

    return files


# --------------------------------------------------
# REQUEST BUILDER
# --------------------------------------------------

def build_request(files, application_id):
    """Build the OCR API request body."""

    return {
        "applicationId": application_id,
        "dossierVersion": 1,
        "files": [
            {
                "fileId": str(uuid.uuid4()),
                "fileName": file.name,
                "filePath": str(file.resolve()),
            }
            for file in files
        ],
    }


# --------------------------------------------------
# OCR REQUEST
# --------------------------------------------------

def execute_ocr_request(application_id, files):
    """Send one OCR request and measure its response time."""

    payload = build_request(files, application_id)

    started_at = time.perf_counter()

    try:
        response = requests.post(
            OCR_URL,
            json=payload,
            timeout=REQUEST_TIMEOUT,
        )

        elapsed = time.perf_counter() - started_at

        try:
            response_body = response.json()
        except ValueError:
            response_body = response.text[:1000]

        return {
            "application_id": application_id,
            "http_status": response.status_code,
            "duration_seconds": round(elapsed, 3),
            "seconds_per_page": round(
                elapsed / TOTAL_PAGES, 3
            ),
            "success": response.ok,
            "response": response_body,
            "error": None if response.ok else str(response_body),
        }

    except requests.RequestException as error:
        elapsed = time.perf_counter() - started_at

        return {
            "application_id": application_id,
            "http_status": None,
            "duration_seconds": round(elapsed, 3),
            "seconds_per_page": round(
                elapsed / TOTAL_PAGES, 3
            ),
            "success": False,
            "response": None,
            "error": str(error),
        }


# --------------------------------------------------
# TEST SCENARIOS
# --------------------------------------------------

def run_sequential(files):
    """Execute five requests sequentially."""

    results = []

    for index in range(1, SEQUENTIAL_REQUESTS + 1):
        application_id = (
            f"PERF-NFR02-SEQUENTIAL-{index}"
        )

        result = execute_ocr_request(
            application_id,
            files,
        )

        results.append(result)

        print(
            f"Sequential {index}: "
            f"{result['duration_seconds']} seconds, "
            f"HTTP {result['http_status']}"
        )

    return results


def run_concurrent(files, concurrency, rounds):
    """Execute requests concurrently in multiple rounds."""

    results = []

    for round_number in range(1, rounds + 1):

        print(
            f"\nConcurrency {concurrency}, "
            f"round {round_number}/{rounds}"
        )

        with ThreadPoolExecutor(
            max_workers=concurrency
        ) as executor:

            futures = []

            for request_number in range(1, concurrency + 1):

                application_id = (
                    f"PERF-NFR02-C{concurrency}"
                    f"-R{round_number}"
                    f"-REQ{request_number}"
                )

                futures.append(
                    executor.submit(
                        execute_ocr_request,
                        application_id,
                        files,
                    )
                )

            for future in as_completed(futures):
                result = future.result()
                results.append(result)

                print(
                    f"{result['application_id']}: "
                    f"{result['duration_seconds']} seconds, "
                    f"HTTP {result['http_status']}"
                )

    return results


# --------------------------------------------------
# RESULT EVALUATION
# --------------------------------------------------

def evaluate_scenario(results):
    successful = [
        item for item in results
        if item["success"]
    ]

    failed = len(results) - len(successful)

    durations = [
        item["duration_seconds"]
        for item in successful
    ]

    seconds_per_page = [
        item["seconds_per_page"]
        for item in successful
    ]

    timing = calculate_metrics(durations)
    page_timing = calculate_metrics(seconds_per_page)

    target_met = (
        len(successful) == len(results)
        and bool(successful)
        and page_timing["average_seconds"]
        < TARGET_SECONDS_PER_PAGE
    )

    return {
        "total_requests": len(results),
        "successful_requests": len(successful),
        "failed_requests": failed,
        "error_rate_percent": calculate_error_rate(
            len(results),
            failed,
        ),
        "request_timing": timing,
        "seconds_per_page": page_timing,
        "target_seconds_per_page": TARGET_SECONDS_PER_PAGE,
        "target_met": target_met,
        "results": results,
    }


# --------------------------------------------------
# MAIN TEST
# --------------------------------------------------

def test_nfr02_ocr_performance():

    files = load_dataset()

    print("=" * 55)
    print("NFR-02 OCR PERFORMANCE TEST")
    print("=" * 55)

    print(f"Dataset: {DATASET_DIR}")
    print(f"PDF files: {len(files)}")
    print(f"Pages per request: {TOTAL_PAGES}")
    print(f"Target: < {TARGET_SECONDS_PER_PAGE} seconds/page")

    sequential_results = run_sequential(files)

    concurrent_2_results = run_concurrent(
        files,
        concurrency=2,
        rounds=CONCURRENT_ROUNDS,
    )

    concurrent_3_results = run_concurrent(
        files,
        concurrency=3,
        rounds=CONCURRENT_ROUNDS,
    )

    report = {
        "test_name": "NFR-02 OCR Performance",
        "endpoint": OCR_URL,
        "dataset": str(DATASET_DIR),
        "scenarios": {
            "sequential": evaluate_scenario(
                sequential_results
            ),
            "concurrency_2": evaluate_scenario(
                concurrent_2_results
            ),
            "concurrency_3": evaluate_scenario(
                concurrent_3_results
            ),
        },
    }

    save_json_report(report, RESULT_FILE)

    print("\n" + "=" * 55)
    print("NFR-02 SUMMARY")
    print("=" * 55)

    for name, scenario in report["scenarios"].items():
        print(f"\n{name}")
        print(
            "Successful: "
            f"{scenario['successful_requests']}/"
            f"{scenario['total_requests']}"
        )
        print(
            "Average seconds/page: "
            f"{scenario['seconds_per_page']['average_seconds']}"
        )
        print(
            "P95 seconds/page: "
            f"{scenario['seconds_per_page']['p95_seconds']}"
        )
        print(
            f"Error rate: {scenario['error_rate_percent']}%"
        )
        print(f"Target met: {scenario['target_met']}")

    print(f"\nReport saved: {RESULT_FILE}")

    # Fail only when all requests in a scenario fail.
    # Performance threshold is recorded separately.
    for name, scenario in report["scenarios"].items():
        assert scenario["successful_requests"] > 0, (
            f"All requests failed in scenario: {name}"
        )
