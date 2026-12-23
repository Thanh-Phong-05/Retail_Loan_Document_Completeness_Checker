import os
import json
import time
import uuid
import re
import requests

from pathlib import Path
from datetime import datetime, timezone
from contextlib import ExitStack
from concurrent.futures import ThreadPoolExecutor, as_completed


# ==================================================
# CONFIGURATION
# ==================================================

PROJECT_ROOT = Path(__file__).resolve().parents[2]

DATASET_DIR = (
    PROJECT_ROOT
    / "docs"
    / "test-dataset"
    / "Dataset_Bo1_Chuan"
)

BASE_URL = os.getenv(
    "BACKEND_URL",
    "http://127.0.0.1:8090"
).rstrip("/")

UPLOAD_URL = f"{BASE_URL}/api/v1/dossiers/upload"

DETAIL_URL = f"{BASE_URL}/api/v1/dossiers"

METRICS_URL = os.getenv(
    "METRICS_URL",
    "http://127.0.0.1:9600/actuator/prometheus"
)

AUTH_TYPE = os.getenv("NFR03_AUTH_TYPE", "basic").lower()

USERNAME = os.getenv("NFR03_USERNAME")
PASSWORD = os.getenv("NFR03_PASSWORD")
BEARER_TOKEN = os.getenv("NFR03_TOKEN")

REQUEST_TIMEOUT = 60
WORKFLOW_TIMEOUT = 180
POLL_INTERVAL = 2

SEQUENTIAL_REQUESTS = 1
CONCURRENT_USERS = 2
CONCURRENT_ROUNDS = 3

RESULT_DIR = PROJECT_ROOT / "tests" / "load" / "results"

RESULT_FILE = RESULT_DIR / "nfr03-python-results.json"


# ==================================================
# AUTHENTICATION
# ==================================================

def build_auth():
    if AUTH_TYPE == "basic":
        if not USERNAME or not PASSWORD:
            raise ValueError(
                "Missing NFR03_USERNAME or NFR03_PASSWORD"
            )

        return requests.auth.HTTPBasicAuth(
            USERNAME,
            PASSWORD
        )

    if AUTH_TYPE == "bearer":
        if not BEARER_TOKEN:
            raise ValueError("Missing NFR03_TOKEN")

        return None

    raise ValueError(
        "NFR03_AUTH_TYPE must be basic or bearer"
    )


def build_headers():
    headers = {
        "Accept": "application/json"
    }

    if AUTH_TYPE == "bearer":
        headers["Authorization"] = (
            f"Bearer {BEARER_TOKEN}"
        )

    return headers


# ==================================================
# DATASET
# ==================================================

def load_dataset():
    if not DATASET_DIR.exists():
        raise FileNotFoundError(
            f"Dataset not found: {DATASET_DIR}"
        )

    files = sorted(DATASET_DIR.glob("*.pdf"))

    if len(files) != 4:
        raise ValueError(
            f"Expected 4 PDF files, found {len(files)}"
        )

    for file in files:
        if file.stat().st_size > 10 * 1024 * 1024:
            raise ValueError(
                f"File exceeds 10 MB: {file.name}"
            )

    return files


# ==================================================
# METRICS
# ==================================================

def calculate_metrics(values):
    if not values:
        return {
            "count": 0,
            "average": None,
            "p95": None,
            "min": None,
            "max": None
        }

    ordered = sorted(values)

    p95_index = max(
        0,
        int(len(ordered) * 0.95 + 0.999999) - 1
    )

    return {
        "count": len(ordered),
        "average": round(
            sum(ordered) / len(ordered), 3
        ),
        "p95": round(
            ordered[p95_index], 3
        ),
        "min": round(ordered[0], 3),
        "max": round(ordered[-1], 3)
    }


def calculate_error_rate(total, failed):
    if total == 0:
        return 0

    return round(failed / total * 100, 2)


# ==================================================
# PROMETHEUS METRICS
# ==================================================

def get_prometheus_metrics():
    try:
        response = requests.get(
            METRICS_URL,
            timeout=15
        )

        response.raise_for_status()

        selected = {}

        keywords = (
            "zeebe_health",
            "zeebe_job_events_total",
            "zeebe_long_polling_queued_current",
            "zeebe_pending_incidents",
            "zeebe_process_instance_creations_total",
            "zeebe_workers_notified"
        )

        for line in response.text.splitlines():
            line = line.strip()

            if not line or line.startswith("#"):
                continue

            if not any(
                keyword in line for keyword in keywords
            ):
                continue

            parts = line.rsplit(None, 1)

            if len(parts) != 2:
                continue

            try:
                selected[parts[0]] = float(parts[1])
            except ValueError:
                continue

        return {
            "available": True,
            "url": METRICS_URL,
            "collected_at": datetime.now(
                timezone.utc
            ).isoformat(),
            "values": selected
        }

    except Exception as exc:
        return {
            "available": False,
            "error": str(exc),
            "values": {}
        }


# ==================================================
# APPLICATION ID
# ==================================================

def create_application_id(label):
    timestamp = datetime.now().strftime(
        "%Y%m%d-%H%M%S-%f"
    )

    return f"NFR03-{label}-{timestamp}"


# ==================================================
# UPLOAD
# ==================================================

def upload_dossier(files, application_id):
    metadata = {
        "applicationId": application_id,
        "productType": "UNSECURED_SALARIED_LOAN",
        "applicantName": "Nguyen Van A"
    }

    auth = build_auth()
    headers = build_headers()

    started = time.perf_counter()

    try:
        with ExitStack() as stack:
            multipart_files = []

            for file_path in files:
                file_handle = stack.enter_context(
                    open(file_path, "rb")
                )

                multipart_files.append(
                    (
                        "files",
                        (
                            file_path.name,
                            file_handle,
                            "application/pdf"
                        )
                    )
                )

            multipart_files.insert(
                0,
                (
                    "metadata",
                    (
                        None,
                        json.dumps(metadata),
                        "application/json"
                    )
                )
            )

            response = requests.post(
                UPLOAD_URL,
                files=multipart_files,
                headers=headers,
                auth=auth,
                timeout=REQUEST_TIMEOUT
            )

        elapsed = time.perf_counter() - started

        try:
            response_data = response.json()
        except ValueError:
            response_data = {
                "raw_response": response.text[:2000]
            }

        return {
            "application_id": application_id,
            "http_status": response.status_code,
            "upload_seconds": round(elapsed, 3),
            "success": response.status_code == 201,
            "response": response_data
        }

    except Exception as exc:
        elapsed = time.perf_counter() - started

        return {
            "application_id": application_id,
            "http_status": None,
            "upload_seconds": round(elapsed, 3),
            "success": False,
            "error": str(exc)
        }


# ==================================================
# WORKFLOW MONITORING
# ==================================================

def wait_for_workflow(application_id):
    url = f"{DETAIL_URL}/{application_id}"

    headers = build_headers()
    auth = build_auth()

    started = time.perf_counter()
    deadline = started + WORKFLOW_TIMEOUT

    last_status = None
    last_documents = []

    while time.perf_counter() < deadline:
        try:
            response = requests.get(
                url,
                headers=headers,
                auth=auth,
                timeout=15
            )

            response.raise_for_status()

            data = response.json()

            last_status = data.get(
                "completenessStatus"
            )

            last_documents = data.get(
                "documents", []
            )

            documents_finished = (
                len(last_documents) > 0
                and all(
                    document.get("status") != "PENDING"
                    for document in last_documents
                )
            )

            if documents_finished:
                return {
                    "completed": True,
                    "workflow_seconds": round(
                        time.perf_counter() - started,
                        3
                    ),
                    "completeness_status": last_status,
                    "documents": last_documents
                }

        except Exception as exc:
            last_status = f"MONITORING_ERROR: {exc}"

        time.sleep(POLL_INTERVAL)

    return {
        "completed": False,
        "workflow_seconds": round(
            time.perf_counter() - started,
            3
        ),
        "completeness_status": last_status,
        "documents": last_documents,
        "timeout_seconds": WORKFLOW_TIMEOUT
    }


# ==================================================
# SINGLE DOSSIER TEST
# ==================================================

def run_single_test(files, label):
    application_id = create_application_id(label)

    print(f"\nStarting: {application_id}")

    overall_started = time.perf_counter()

    upload_result = upload_dossier(
        files,
        application_id
    )

    result = {
        **upload_result,
        "workflow_completed": False,
        "workflow_seconds": None
    }

    if upload_result["success"]:
        workflow_result = wait_for_workflow(
            application_id
        )

        result.update({
            "workflow_completed": workflow_result[
                "completed"
            ],
            "workflow_seconds": workflow_result[
                "workflow_seconds"
            ],
            "completeness_status": workflow_result[
                "completeness_status"
            ],
            "documents": workflow_result[
                "documents"
            ]
        })

    result["total_seconds"] = round(
        time.perf_counter() - overall_started,
        3
    )

    print(
        f"Upload HTTP: {result['http_status']} | "
        f"Upload: {result['upload_seconds']}s | "
        f"Workflow: {result['workflow_seconds']}s"
    )

    return result


# ==================================================
# TEST SCENARIOS
# ==================================================

def run_sequential(files):
    print("\n========== SEQUENTIAL TEST ==========")

    results = []

    for index in range(SEQUENTIAL_REQUESTS):
        result = run_single_test(
            files,
            f"SEQ-{index + 1}"
        )

        results.append(result)

    return results


def run_concurrent(files):
    print("\n========== CONCURRENT TEST ==========")

    results = []

    for round_number in range(
        1,
        CONCURRENT_ROUNDS + 1
    ):
        print(
            f"\nConcurrent round "
            f"{round_number}/{CONCURRENT_ROUNDS}"
        )

        with ThreadPoolExecutor(
            max_workers=CONCURRENT_USERS
        ) as executor:

            futures = [
                executor.submit(
                    run_single_test,
                    files,
                    f"R{round_number}-VU{user_number}"
                )
                for user_number in range(
                    1,
                    CONCURRENT_USERS + 1
                )
            ]

            for future in as_completed(futures):
                results.append(future.result())

    return results


# ==================================================
# SUMMARY
# ==================================================

def build_summary(results):
    upload_successes = [
        item for item in results
        if item["success"]
    ]

    upload_failures = len(results) - len(
        upload_successes
    )

    workflow_successes = [
        item for item in upload_successes
        if item["workflow_completed"]
    ]

    upload_times = [
        item["upload_seconds"]
        for item in results
    ]

    workflow_times = [
        item["workflow_seconds"]
        for item in workflow_successes
    ]

    return {
        "total_upload_requests": len(results),
        "successful_uploads": len(upload_successes),
        "failed_uploads": upload_failures,
        "upload_error_rate_percent": calculate_error_rate(
            len(results),
            upload_failures
        ),
        "workflow_completed": len(workflow_successes),
        "workflow_incomplete_or_timeout": (
            len(upload_successes) - len(workflow_successes)
        ),
        "upload_latency_seconds": calculate_metrics(
            upload_times
        ),
        "workflow_latency_seconds": calculate_metrics(
            workflow_times
        )
    }


# ==================================================
# MAIN
# ==================================================

def main():
    print("======================================")
    print("NFR-03 WORKFLOW LOAD TEST")
    print("======================================")

    files = load_dataset()

    print(f"Dataset: {DATASET_DIR}")
    print(f"PDF files: {len(files)}")
    print(f"Concurrent users: {CONCURRENT_USERS}")
    print(f"Concurrent rounds: {CONCURRENT_ROUNDS}")

    # Validate authentication before starting.
    build_auth()

    metrics_before = get_prometheus_metrics()

    sequential_results = run_sequential(files)

    concurrent_results = run_concurrent(files)

    all_results = (
        sequential_results + concurrent_results
    )

    metrics_after = get_prometheus_metrics()

    RESULT_DIR.mkdir(
        parents=True,
        exist_ok=True
    )

    report = {
        "test_name": "NFR-03 Workflow Load Test",
        "started_at": datetime.now(
            timezone.utc
        ).isoformat(),
        "configuration": {
            "backend_url": BASE_URL,
            "dataset": str(DATASET_DIR),
            "pdf_count": len(files),
            "sequential_requests": SEQUENTIAL_REQUESTS,
            "concurrent_users": CONCURRENT_USERS,
            "concurrent_rounds": CONCURRENT_ROUNDS,
            "workflow_timeout_seconds": WORKFLOW_TIMEOUT
        },
        "sequential_results": sequential_results,
        "concurrent_results": concurrent_results,
        "summary": build_summary(all_results),
        "zeebe_metrics": {
            "before": metrics_before,
            "after": metrics_after
        }
    }

    with open(
        RESULT_FILE,
        "w",
        encoding="utf-8"
    ) as file:
        json.dump(
            report,
            file,
            indent=4,
            ensure_ascii=False
        )

    print("\n========== SUMMARY ==========")

    print(
        json.dumps(
            report["summary"],
            indent=4,
            ensure_ascii=False
        )
    )

    print(f"\nReport saved: {RESULT_FILE}")


if __name__ == "__main__":
    main()
