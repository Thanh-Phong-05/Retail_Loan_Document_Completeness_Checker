"""Read-only integrity check for the Sprint 6 demo catalogue. Python 3.10+."""
from __future__ import annotations

import argparse
import calendar
import hashlib
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parents[1]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_file(item, path):
    name = path.relative_to(REPO).as_posix()
    require(item["path"] == name, f"Wrong path: {name}")
    require(path.is_file() and not path.is_symlink(), f"Missing file: {name}")
    data = path.read_bytes()
    require(item["size_bytes"] == len(data), f"Size mismatch: {name}")
    require(item["sha256"] == hashlib.sha256(data).hexdigest(), f"SHA-256 mismatch: {name}")


def verify_statement(path, periods):
    import pymupdf

    with pymupdf.open(path) as doc:
        require(len(doc) == len(periods), f"{path.name} length")
        for page, month in zip(doc, periods):
            text = page.get_text()
            year, number = map(int, month.split("-"))
            suffix = f"{number:02d}/{year}"
            end = calendar.monthrange(year, number)[1]
            heading = f"KỲ SAO KÊ: THÁNG {suffix} (01/{suffix} - {end}/{suffix})"
            require(re.findall(r"^KỲ SAO KÊ:.*$", text, re.MULTILINE) == [heading], f"{path.name} {month}")
            require(f"Trang {number-7}/3" in text and "DỮ LIỆU MÔ PHỎNG" in text, f"{month} footer or label")
            dates = re.findall(r"^(\d\d)/(\d\d/\d{4})$", text, re.MULTILINE)
            require(dates and all(date == suffix and 1 <= int(day) <= end for day, date in dates), f"{month} dates")


# Scenario labels are evaluated at the specified checkpoint, never inferred from an exported status.
CHECKPOINTS = (
    ("READY", "AFTER_CONFIRMATION", "CONFIRMED"),
    ("INCOMPLETE", "MISSING_BACK_SIDE", "AFTER_REVIEW"),
    ("INCOMPLETE", "MISSING_STATEMENT_PERIOD", "AFTER_REVIEW"),
    ("NEEDS_REVIEW", "BLURRY_ID", "AFTER_REVIEW"),
    ("NEEDS_REVIEW", "UNKNOWN_PAGE_BEFORE_REVIEW", "BEFORE_REVIEW"),
    ("QUARANTINED", "SCANNER_VERDICT", "CLEAN_RESUBMISSION"),
    ("IN_REVIEW", "CONCURRENT_FIELD_EDIT", "AFTER_RESUBMISSION"),
    ("EXCEPTION_HOLD", "BEFORE_CHECKER_DECISION", "AFTER_CHECKER_DECISION"),
    ("STALE", "AFTER_POLICY_CHANGE", "BEFORE_POLICY_CHANGE"),
    ("DEGRADED_FLOW", "AI_OUTAGE", "MANUAL_REVIEW"),
    ("SEALED_EXPORT", "OFFLINE_VERIFICATION", "REEXPORT_SEALED_01"),
)


def verify(pdf=False):
    manifest = json.loads((ROOT / "DEMO_11_Manifest.json").read_bytes())
    gt = ROOT / "GroundTruth_4_Bo_Ho_So.json"
    check_file(manifest["ground_truth"], gt)
    truth = json.loads(gt.read_bytes())
    cases = truth["test_cases"]
    assessment = truth["dataset_info"]["statementPeriodAssessment"]
    require(len(cases) == 4 and truth["dataset_info"]["submissionDate"] == "2026-11-08", "GroundTruth scope")
    required = ["2026-08", "2026-09", "2026-10"]
    require(assessment["requiredMonths"] == assessment["observedMonthsInStatements"] == required, "Demo window")
    scenarios = manifest["scenarios"]
    require(len(scenarios) == 11 and manifest["checksum_algorithm"] == "SHA-256", "Manifest scope")
    require(manifest["manifest_version"] == "1.2.0", "Unexpected manifest version")
    bundles = {}
    folders = {}
    total = 0
    for n, scenario in enumerate(scenarios, 1):
        key = f"DEMO-{n:02d}"
        require(scenario["demo_id"] == key, f"Expected {key}")
        require((scenario["expected_status"], scenario["check_at"], scenario["export_phase"]) ==
                CHECKPOINTS[n - 1], f"{key} business checkpoint")
        folder, = ROOT.glob(key + "_*")
        require(folder.is_dir() and not folder.is_symlink(), f"{key} directory")
        folders[key] = folder.relative_to(REPO).as_posix() + "/"
        require(scenario["dataset_dir"] == folders[key], f"{key} path")
        paths = sorted((p for p in folder.iterdir() if p.suffix != ".md"), key=lambda p: p.name)
        entries = scenario["files"]
        require(paths and len(entries) == len(paths), f"{key} inventory")
        bundle = hashlib.sha256()
        for entry, path in zip(entries, paths):
            check_file(entry, path)
            bundle.update(f"{entry['sha256']}  {entry['path']}\n".encode("utf-8"))
            total += 1
        result = scenario["checksum_bundle"]
        require(result["algorithm"] == "SHA-256" and result["bundle_hash"] == bundle.hexdigest(), f"{key} bundle")
        bundles[key] = bundle.hexdigest()
        if n <= 4:
            case = cases[n - 1]
            docs = case["documents"] + case.get("supplementaryFiles", [])
            require(case["folder"] == folder.name and case["submissionDate"] == truth["dataset_info"]["submissionDate"], key)
            require(sorted(x["fileName"] for x in docs) == [p.name for p in paths], f"{key} file set")
            status = ("READY_FOR_CREDIT_REVIEW", "INCOMPLETE", "INCOMPLETE", "REVIEW_NEEDED")[n - 1]
            require(scenario["expected_completeness_status"] == case["completenessStatus"] == status, f"{key} status")
            statement, = [x for x in docs if x["documentClass"] == "BANK_STATEMENT"]
            gap = n == 3
            expected = required[1:] if gap else required
            require(statement["observedPeriods"] == expected and statement["pageCount"] == len(expected), f"{key} pages")
            if pdf:
                verify_statement(folder / statement["fileName"], expected)
            require(statement["fileStatus"] == ("PERIOD_GAP" if gap else "VALID"), f"{key} statement")
            require(statement["missingPeriod"] == ("2026-08" if gap else None)
                    and not statement["additionalMissingPeriods"] and not statement["issuePageAnchors"], f"{key} period")
            require([x["code"] for x in case["businessErrors"]] ==
                    [[], ["MISSING_BACK_SIDE"], ["PERIOD_GAP"], ["BLURRY"]][n - 1], f"{key} errors")
        elif n >= 6:
            base = "DEMO-04" if n == 10 else "DEMO-01"
            require(scenario["source_dossier"] == base and scenario["source_bundle_sha256"] == bundles[base], f"{key} base")
            if n >= 7:
                spec, = paths
                cfg = json.loads(spec.read_bytes())
                if n == 7:
                    edits = []
                    for session, status in (("session_a", 200), ("session_b", 409)):
                        request = cfg[session]
                        require(request["action"] == "PATCH /api/v1/dossiers/DEMO-07/fields/verify"
                                and request["expected_http"] == status and request["body"]["dossierVersion"] == 1,
                                f"{key} {session} request")
                        edit, = request["body"]["fields"]
                        edits.append(edit)
                    a, b = edits
                    require(a["fieldKey"] == b["fieldKey"] and a["verifiedValue"] != b["verifiedValue"]
                            and a["expectedFieldRevision"] == b["expectedFieldRevision"] == 0
                            and cfg["session_b"]["expected_error"] == "VERSION_CONFLICT", f"{key} conflict")
                if n == 8:
                    require(cfg["maker_account"] != cfg["checker_account"]
                            and cfg["negative_test"]["actor"] == cfg["maker_account"]
                            and cfg["negative_test"]["expected_http"] == 403
                            and cfg["positive_test"]["actor"] == cfg["checker_account"]
                            and cfg["positive_test"]["expected_http"] == 200, f"{key} maker-checker")
                if n == 9:
                    require(cfg["initial_policy_version"] != cfg["updated_policy_version"]
                            and cfg["expected_status_after"] == "STALE"
                            and cfg["expected_confirm_http_when_stale"] == 409, f"{key} policy")
                if n == 10:
                    require(cfg["expected_ui_banner"] == "AiDegradedModeBanner"
                            and cfg["expected_flow"].startswith("DEGRADED_FLOW"), f"{key} outage")
                if n == 11:
                    require(cfg["schema_version"] == "1.3" and sorted(cfg["expected_archive_entries"]) ==
                            ["evidence.csv", "evidence.json", "manifest.json", "report.docx"], f"{key} ZIP")
                require(cfg["demo_id"] == key and cfg.get("base_dataset", folders[base]) == folders[base]
                        and cfg.get("source_dossier", base) == base, f"{key} config")
        print(key, len(entries), "OK")
    print(f"Verified {total} files, {len(bundles)} bundles and GroundTruth. No approval implied.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pdf", action="store_true", help="Also check statement pages using PyMuPDF")
    verify(parser.parse_args().pdf)
