#!/usr/bin/env bash
# ==============================================================================
# Retail Loan Document Completeness Checker — Sprint 5 (OPS-02, OPS-04, NFR-05)
# Script: scripts/backup_restore_reconcile.sh
# Author: Dang Khanh Hop (Scrum Master / Process Coordinator)
#
# Modes:
#   backup          Backup SQL Server (WITH INIT, FORMAT, CHECKSUM + .sha256),
#                   Camunda 8.5 volumes (zeebe-data, elastic-data), and pre-restore counts.
#   restore <dir>   Verify SHA-256, RESTORE VERIFYONLY, restore SQL Server & Camunda volumes,
#                   and compare pre/post-restore row counts.
#   drill           Full DR drill: backup -> simulate container crash -> restore -> reconcile
#                   (marks mismatched/expired READY dossiers as STALE, preserves immutable history).
#
# Required environment variables (NEVER hardcode secrets):
#   DB_PASSWORD     SQL Server SA password (required)
#
# Optional environment variables:
#   DB_CONTAINER          Docker container name for SQL Server (default: loan-db)
#   DB_USER               SQL Server login (default: sa)
#   DB_NAME               Database name (default: RetailLoanDB)
#   SQLCMD_PATH           Path to sqlcmd inside container (default: /opt/mssql-tools18/bin/sqlcmd)
#   BACKUP_ROOT           Host directory for backup artifacts (default: ./backups/nfr05)
#   CAMUNDA_COMPOSE_FILE  Camunda 8.5 compose file (default: docs/testing/confirm-camunda85.compose.yaml)
#   CAMUNDA_PROJECT       Compose project name for Camunda 8.5 (default: confirm85it)
#   EXPECTED_POLICY_VER   Expected active policy version for reconciliation (default: 2.0)
#   EVIDENCE_TTL_DAYS     Max age in days for evidence before STALE (default: 30)
# ==============================================================================

set -euo pipefail

# Prevent Git Bash (MSYS2) on Windows from rewriting Linux container paths like /opt/mssql-tools18/bin/sqlcmd
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

DB_CONTAINER="${DB_CONTAINER:-loan-db}"
DB_USER="${DB_USER:-sa}"
DB_NAME="${DB_NAME:-RetailLoanDB}"
SQLCMD_PATH="${SQLCMD_PATH:-/opt/mssql-tools18/bin/sqlcmd}"
BACKUP_ROOT="${BACKUP_ROOT:-./backups/nfr05}"
CAMUNDA_COMPOSE_FILE="${CAMUNDA_COMPOSE_FILE:-docs/testing/confirm-camunda85.compose.yaml}"
CAMUNDA_PROJECT="${CAMUNDA_PROJECT:-confirm85it}"
EXPECTED_POLICY_VER="${EXPECTED_POLICY_VER:-2.0}"
EVIDENCE_TTL_DAYS="${EVIDENCE_TTL_DAYS:-30}"

log() {
  printf '[%s] %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$*" >&2
}

host_path() {
  local dir="$1"
  (cd "${dir}" && (pwd -W 2>/dev/null || pwd))
}

die() {
  printf '[ERROR] %s\n' "$*" >&2
  exit 1
}

usage() {
  cat <<'EOF'
Usage:
  DB_PASSWORD='<secret>' bash scripts/backup_restore_reconcile.sh backup
  DB_PASSWORD='<secret>' bash scripts/backup_restore_reconcile.sh restore <backup_dir>
  DB_PASSWORD='<secret>' bash scripts/backup_restore_reconcile.sh drill
EOF
  exit 1
}

require_env() {
  if [[ -z "${DB_PASSWORD:-}" ]]; then
    die "DB_PASSWORD environment variable is required (never hardcode passwords)."
  fi
  command -v docker >/dev/null 2>&1 || die "docker CLI is not installed or not on PATH."
}

compute_sha256() {
  local target_file="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "${target_file}"
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "${target_file}"
  else
    die "Neither sha256sum nor shasum is available."
  fi
}

verify_sha256() {
  local checksum_file="$1"
  local base_dir
  base_dir="$(dirname "${checksum_file}")"
  local file_name
  file_name="$(basename "${checksum_file}")"
  if command -v sha256sum >/dev/null 2>&1; then
    (cd "${base_dir}" && sha256sum -c "${file_name}")
  elif command -v shasum >/dev/null 2>&1; then
    (cd "${base_dir}" && shasum -a 256 -c "${file_name}")
  else
    die "Neither sha256sum nor shasum is available."
  fi
}

run_sql() {
  local database="$1"
  local query="$2"
  docker exec -i "${DB_CONTAINER}" "${SQLCMD_PATH}" \
    -S localhost -U "${DB_USER}" -P "${DB_PASSWORD}" \
    -d "${database}" -C -b -h -1 -W -s $'\t' -Q "${query}"
}

capture_table_counts() {
  local out_file="$1"
  log "Capturing row counts from ${DB_NAME} -> ${out_file}"
  # Schema on develop (888d412):
  #   applications / decision_history / dossier_decision_history / WorkerExecutionLogs / audit_logs
  # Uses OBJECT_ID fallback so both snake_case and quoted PascalCase names are resolved cleanly.
  local sql_counts="
SET NOCOUNT ON;
DECLARE @tables TABLE (logical_name NVARCHAR(128), physical_name NVARCHAR(256));
INSERT INTO @tables VALUES
  (N'applications',             COALESCE(CASE WHEN OBJECT_ID(N'dbo.applications', N'U') IS NOT NULL THEN N'dbo.applications' END, CASE WHEN OBJECT_ID(N'dbo.Applications', N'U') IS NOT NULL THEN N'dbo.Applications' END)),
  (N'decision_history',         COALESCE(CASE WHEN OBJECT_ID(N'dbo.decision_history', N'U') IS NOT NULL THEN N'dbo.decision_history' END, CASE WHEN OBJECT_ID(N'dbo.DecisionHistory', N'U') IS NOT NULL THEN N'dbo.DecisionHistory' END)),
  (N'dossier_decision_history', COALESCE(CASE WHEN OBJECT_ID(N'dbo.dossier_decision_history', N'U') IS NOT NULL THEN N'dbo.dossier_decision_history' END, CASE WHEN OBJECT_ID(N'dbo.DossierDecisionHistory', N'U') IS NOT NULL THEN N'dbo.DossierDecisionHistory' END)),
  (N'worker_execution_logs',    COALESCE(CASE WHEN OBJECT_ID(N'dbo.WorkerExecutionLogs', N'U') IS NOT NULL THEN N'dbo.[WorkerExecutionLogs]' END, CASE WHEN OBJECT_ID(N'dbo.worker_execution_logs', N'U') IS NOT NULL THEN N'dbo.worker_execution_logs' END)),
  (N'audit_logs',               COALESCE(CASE WHEN OBJECT_ID(N'dbo.audit_logs', N'U') IS NOT NULL THEN N'dbo.audit_logs' END, CASE WHEN OBJECT_ID(N'dbo.AuditLogs', N'U') IS NOT NULL THEN N'dbo.AuditLogs' END)),
  (N'dossier_versions',         COALESCE(CASE WHEN OBJECT_ID(N'dbo.dossier_versions', N'U') IS NOT NULL THEN N'dbo.dossier_versions' END, CASE WHEN OBJECT_ID(N'dbo.DossierVersions', N'U') IS NOT NULL THEN N'dbo.DossierVersions' END)),
  (N'document_files',           COALESCE(CASE WHEN OBJECT_ID(N'dbo.document_files', N'U') IS NOT NULL THEN N'dbo.document_files' END, CASE WHEN OBJECT_ID(N'dbo.DocumentFiles', N'U') IS NOT NULL THEN N'dbo.DocumentFiles' END)),
  (N'dossier_snapshots',        COALESCE(CASE WHEN OBJECT_ID(N'dbo.dossier_snapshots', N'U') IS NOT NULL THEN N'dbo.dossier_snapshots' END, CASE WHEN OBJECT_ID(N'dbo.DossierSnapshots', N'U') IS NOT NULL THEN N'dbo.DossierSnapshots' END)),
  (N'exception_requests',       COALESCE(CASE WHEN OBJECT_ID(N'dbo.exception_requests', N'U') IS NOT NULL THEN N'dbo.exception_requests' END, CASE WHEN OBJECT_ID(N'dbo.ExceptionRequests', N'U') IS NOT NULL THEN N'dbo.ExceptionRequests' END));

DECLARE @logical NVARCHAR(128), @phys NVARCHAR(256), @sql NVARCHAR(MAX), @cnt BIGINT;
DECLARE cur CURSOR LOCAL FAST_FORWARD FOR SELECT logical_name, physical_name FROM @tables;
OPEN cur;
FETCH NEXT FROM cur INTO @logical, @phys;
WHILE @@FETCH_STATUS = 0
BEGIN
  IF @phys IS NULL
    PRINT @logical + CHAR(9) + N'TABLE_NOT_FOUND' + CHAR(9) + N'-1';
  ELSE
  BEGIN
    SET @sql = N'SELECT @c = COUNT_BIG(*) FROM ' + @phys;
    EXEC sp_executesql @sql, N'@c BIGINT OUTPUT', @c = @cnt OUTPUT;
    PRINT @logical + CHAR(9) + @phys + CHAR(9) + CAST(@cnt AS NVARCHAR(30));
  END
  FETCH NEXT FROM cur INTO @logical, @phys;
END
CLOSE cur;
DEALLOCATE cur;
"
  printf 'logical_table\tphysical_table\trow_count\n' > "${out_file}"
  run_sql "${DB_NAME}" "${sql_counts}" | tr -d '\r' >> "${out_file}"
}

backup_camunda_volumes() {
  local backup_dir="$1"
  local vol_dir="${backup_dir}/camunda_volumes"
  mkdir -p "${vol_dir}"
  local backed_up=0

  for suffix in zeebe-data elastic-data; do
    local vol_name="${CAMUNDA_PROJECT}_${suffix}"
    if docker volume inspect "${vol_name}" >/dev/null 2>&1; then
      log "Backing up Camunda 8.5 volume ${vol_name}..."
      docker run --rm \
        -v "${vol_name}:/source:ro" \
        -v "$(host_path "${vol_dir}"):/backup" \
        alpine:3.20 sh -c "cd /source && tar -czf /backup/${vol_name}.tar.gz ."
      (cd "${vol_dir}" && compute_sha256 "${vol_name}.tar.gz" > "${vol_name}.tar.gz.sha256")
      backed_up=$((backed_up + 1))
    else
      log "Camunda 8.5 volume ${vol_name} not present (skipping volume archive)."
    fi
  done

  if [[ -f "${CAMUNDA_COMPOSE_FILE}" ]]; then
    cp "${CAMUNDA_COMPOSE_FILE}" "${vol_dir}/compose-snapshot.yaml"
  fi
  printf 'camunda_project=%s\ncompose_file=%s\nvolumes_archived=%d\n' \
    "${CAMUNDA_PROJECT}" "${CAMUNDA_COMPOSE_FILE}" "${backed_up}" > "${vol_dir}/camunda_meta.txt"
}

restore_camunda_volumes() {
  local backup_dir="$1"
  local vol_dir="${backup_dir}/camunda_volumes"
  if [[ ! -d "${vol_dir}" ]]; then
    log "No camunda_volumes directory in ${backup_dir}; skipping Camunda volume restore."
    return 0
  fi

  for archive in "${vol_dir}"/*.tar.gz; do
    [[ -e "${archive}" ]] || continue
    local base_name
    base_name="$(basename "${archive}")"
    local vol_name="${base_name%.tar.gz}"
    local sha_file="${archive}.sha256"
    if [[ -f "${sha_file}" ]]; then
      log "Verifying SHA-256 for ${base_name}..."
      verify_sha256 "${sha_file}"
    fi
    docker volume create "${vol_name}" >/dev/null
    log "Restoring Camunda 8.5 volume ${vol_name}..."
    docker run --rm \
      -v "${vol_name}:/target" \
      -v "$(host_path "${vol_dir}"):/backup:ro" \
      alpine:3.20 sh -c "rm -rf /target/* /target/.[!.]* 2>/dev/null || true; tar -xzf /backup/${base_name} -C /target"
  done
}

do_backup() {
  local ts
  ts="$(date -u '+%Y%m%d_%H%M%S')"
  local backup_dir="${BACKUP_ROOT}/backup_${ts}"
  mkdir -p "${backup_dir}"

  local bak_name="${DB_NAME}_${ts}.bak"
  local container_bak="/var/opt/mssql/backup/${bak_name}"

  log "=== [BACKUP] Starting SQL Server + Camunda 8.5 backup into ${backup_dir} ==="
  capture_table_counts "${backup_dir}/counts_before.tsv"

  docker exec "${DB_CONTAINER}" mkdir -p /var/opt/mssql/backup
  log "Running BACKUP DATABASE [${DB_NAME}] WITH INIT, FORMAT, CHECKSUM..."
  run_sql "master" "BACKUP DATABASE [${DB_NAME}] TO DISK = N'${container_bak}' WITH INIT, FORMAT, CHECKSUM, STATS = 10;"

  docker cp "${DB_CONTAINER}:${container_bak}" "${backup_dir}/${bak_name}"
  (cd "${backup_dir}" && compute_sha256 "${bak_name}" > "${bak_name}.sha256")
  log "Generated checksum: ${backup_dir}/${bak_name}.sha256"

  backup_camunda_volumes "${backup_dir}"

  local git_sha
  git_sha="$(git rev-parse --short HEAD 2>/dev/null || echo 'unknown')"
  local bak_sha
  bak_sha="$(awk '{print $1}' "${backup_dir}/${bak_name}.sha256")"
  cat > "${backup_dir}/manifest.json" <<EOF
{
  "backupTimestampUtc": "$(date -u '+%Y-%m-%dT%H:%M:%SZ')",
  "gitCommit": "${git_sha}",
  "databaseName": "${DB_NAME}",
  "backupFile": "${bak_name}",
  "backupSha256": "${bak_sha}",
  "camundaProject": "${CAMUNDA_PROJECT}",
  "rpoTargetHours": 24,
  "rtoTargetHours": 8
}
EOF

  log "=== [BACKUP] Completed successfully: ${backup_dir} ==="
  printf '%s\n' "${backup_dir}"
}

do_restore() {
  local backup_dir="$1"
  [[ -d "${backup_dir}" ]] || die "Backup directory does not exist: ${backup_dir}"

  local bak_file
  bak_file="$(find "${backup_dir}" -maxdepth 1 -name '*.bak' | head -n 1)"
  [[ -n "${bak_file}" ]] || die "No .bak file found in ${backup_dir}"
  local bak_name
  bak_name="$(basename "${bak_file}")"
  local sha_file="${bak_file}.sha256"
  [[ -f "${sha_file}" ]] || die "Missing SHA-256 checksum file: ${sha_file}"

  log "=== [RESTORE] Verifying SHA-256 checksum for ${bak_name} ==="
  verify_sha256 "${sha_file}"

  local container_bak="/var/opt/mssql/backup/${bak_name}"
  docker exec "${DB_CONTAINER}" mkdir -p /var/opt/mssql/backup
  docker cp "${bak_file}" "${DB_CONTAINER}:${container_bak}"

  log "Running RESTORE VERIFYONLY WITH CHECKSUM..."
  run_sql "master" "RESTORE VERIFYONLY FROM DISK = N'${container_bak}' WITH CHECKSUM;"

  log "Restoring database [${DB_NAME}] WITH REPLACE, CHECKSUM, RECOVERY..."
  run_sql "master" "
IF DB_ID(N'${DB_NAME}') IS NOT NULL
BEGIN
  ALTER DATABASE [${DB_NAME}] SET SINGLE_USER WITH ROLLBACK IMMEDIATE;
END;
RESTORE DATABASE [${DB_NAME}] FROM DISK = N'${container_bak}' WITH REPLACE, CHECKSUM, RECOVERY, STATS = 10;
ALTER DATABASE [${DB_NAME}] SET MULTI_USER;
"

  restore_camunda_volumes "${backup_dir}"
  capture_table_counts "${backup_dir}/counts_after.tsv"

  log "=== [RESTORE] Comparing pre-restore vs post-restore table counts ==="
  if [[ -f "${backup_dir}/counts_before.tsv" ]]; then
    awk -F'\t' '
      NR==FNR { if (NR>1) before[$1]=$3; next }
      FNR==1 { print "logical_table\tphysical_table\tbefore_restore\tafter_restore\tstatus"; next }
      {
        b = ($1 in before) ? before[$1] : "N/A";
        st = (b == $3) ? "MATCH" : "MISMATCH";
        print $1 "\t" $2 "\t" b "\t" $3 "\t" st;
      }
    ' "${backup_dir}/counts_before.tsv" "${backup_dir}/counts_after.tsv" > "${backup_dir}/counts_diff.tsv"
    cat "${backup_dir}/counts_diff.tsv" >&2
  fi
  log "=== [RESTORE] Completed successfully ==="
}

do_reconcile() {
  local backup_dir="$1"
  local stale_out="${backup_dir}/reconciled_stale_dossiers.tsv"
  local pii_out="${backup_dir}/pii_audit_scan.tsv"

  log "=== [RECONCILE] Checking READY_FOR_CREDIT_REVIEW dossiers for hash/policy/expiry drift ==="
  # Business rule (OPS-04 / NFR-05 / REV-04):
  # - NEVER auto-promote to READY_FOR_CREDIT_REVIEW.
  # - NEVER UPDATE or DELETE prior signed records in decision_history / dossier_decision_history.
  # - Mark affected READY_FOR_CREDIT_REVIEW dossiers as STALE with standardized staleReasonCode,
  #   append immutable MARKED_STALE row to decision_history + DOSSIER_MARKED_STALE to audit_logs.
  local sql_reconcile="
SET NOCOUNT ON;
DECLARE @now DATETIME2(7) = SYSUTCDATETIME();
DECLARE @ttlDays INT = ${EVIDENCE_TTL_DAYS};
DECLARE @staleCandidates TABLE (
  application_id VARCHAR(50),
  lender_id VARCHAR(50),
  latest_version INT,
  reason_code VARCHAR(50),
  reason_detail NVARCHAR(500)
);

CREATE TABLE #expiredExceptions (application_id VARCHAR(50));
IF OBJECT_ID(N'dbo.exception_requests', N'U') IS NOT NULL
   AND COL_LENGTH(N'dbo.exception_requests', N'expires_at') IS NOT NULL
BEGIN
  EXEC sp_executesql N'
    INSERT INTO #expiredExceptions (application_id)
    SELECT DISTINCT application_id
    FROM dbo.exception_requests
    WHERE status = ''APPROVED'' AND expires_at IS NOT NULL AND expires_at < SYSUTCDATETIME();
  ';
END;

CREATE TABLE #validSnapshots (application_id VARCHAR(50), dossier_version INT);
IF OBJECT_ID(N'dbo.dossier_snapshots', N'U') IS NOT NULL
   AND COL_LENGTH(N'dbo.dossier_snapshots', N'snapshot_sha256') IS NOT NULL
BEGIN
  EXEC sp_executesql N'
    INSERT INTO #validSnapshots (application_id, dossier_version)
    SELECT DISTINCT application_id, dossier_version
    FROM dbo.dossier_snapshots
    WHERE snapshot_sha256 IS NOT NULL AND LEN(snapshot_sha256) = 64;
  ';
END;

;WITH LatestVer AS (
  SELECT application_id, MAX(version_number) AS max_ver
  FROM dbo.dossier_versions
  GROUP BY application_id
)
INSERT INTO @staleCandidates (application_id, lender_id, latest_version, reason_code, reason_detail)
SELECT
  a.application_id,
  COALESCE(NULLIF(a.lender_id, ''), 'LENDER_DEFAULT'),
  COALESCE(lv.max_ver, 1),
  CASE
    WHEN NOT EXISTS (
      SELECT 1 FROM dbo.dossier_versions dv
      JOIN dbo.document_files df ON df.dossier_version_id = dv.dossier_version_id
      WHERE dv.application_id = a.application_id AND dv.version_number = COALESCE(lv.max_ver, 1)
    ) THEN 'MANIFEST_CHANGED'
    WHEN OBJECT_ID(N'dbo.dossier_snapshots', N'U') IS NOT NULL
      AND COL_LENGTH(N'dbo.dossier_snapshots', N'snapshot_sha256') IS NOT NULL
      AND NOT EXISTS (
        SELECT 1 FROM #validSnapshots vs
        WHERE vs.application_id = a.application_id
          AND vs.dossier_version = COALESCE(lv.max_ver, 1)
      ) THEN 'MANIFEST_CHANGED'
    WHEN EXISTS (
      SELECT 1 FROM dbo.dossier_versions dv
      WHERE dv.application_id = a.application_id
        AND dv.version_number = COALESCE(lv.max_ver, 1)
        AND DATEDIFF(DAY, dv.created_at, @now) > @ttlDays
    ) THEN 'EVIDENCE_OR_EXCEPTION_EXPIRED'
    WHEN EXISTS (
      SELECT 1 FROM #expiredExceptions ee
      WHERE ee.application_id = a.application_id
    ) THEN 'EVIDENCE_OR_EXCEPTION_EXPIRED'
    ELSE NULL
  END AS reason_code,
  N'Post-restore reconciliation detected unverified/expired snapshot or manifest drift; marked STALE (read-only history preserved).'
FROM dbo.applications a
LEFT JOIN LatestVer lv ON lv.application_id = a.application_id
WHERE a.completeness_status = 'READY_FOR_CREDIT_REVIEW';

DROP TABLE #expiredExceptions;
DROP TABLE #validSnapshots;

DELETE FROM @staleCandidates WHERE reason_code IS NULL;

-- Update active status to STALE (never auto-promote to READY)
UPDATE a
SET a.completeness_status = 'STALE',
    a.stale_reason_code = sc.reason_code,
    a.stale_reason_detail = sc.reason_detail,
    a.stale_at = @now,
    a.reopen_required_confirmation = 1
FROM dbo.applications a
JOIN @staleCandidates sc ON sc.application_id = a.application_id;

-- Append immutable MARKED_STALE record to decision_history (append-only, never modifies prior rows)
IF OBJECT_ID(N'dbo.decision_history', N'U') IS NOT NULL
BEGIN
  INSERT INTO dbo.decision_history (
    decision_id, application_id, lender_id, dossier_version,
    decision_type, decision_status, decided_by, reviewer_name,
    stale_reason_code, affected_document_types, note, previous_decision_id, decided_at
  )
  SELECT
    CONVERT(VARCHAR(50), NEWID()),
    sc.application_id,
    sc.lender_id,
    sc.latest_version,
    'MARKED_STALE',
    'STALE',
    'system-reconcile',
    N'Post-Restore Reconciliation Job',
    sc.reason_code,
    NULL,
    sc.reason_detail,
    (SELECT TOP 1 dh.decision_id FROM dbo.decision_history dh
     WHERE dh.application_id = sc.application_id AND dh.decision_status = 'READY_FOR_CREDIT_REVIEW'
     ORDER BY dh.decided_at DESC),
    @now
  FROM @staleCandidates sc;
END;

-- Append audit event to audit_logs (no PII)
IF OBJECT_ID(N'dbo.audit_logs', N'U') IS NOT NULL
BEGIN
  INSERT INTO dbo.audit_logs (audit_log_id, application_id, action, details, created_at)
  SELECT
    CONVERT(VARCHAR(50), NEWID()),
    sc.application_id,
    'DOSSIER_MARKED_STALE',
    N'applicationId=' + sc.application_id + N' | version=' + CAST(sc.latest_version AS NVARCHAR(10))
      + N' | before=READY_FOR_CREDIT_REVIEW | after=STALE | staleReasonCode=' + sc.reason_code
      + N' | triggeredBy=system-reconcile',
    @now
  FROM @staleCandidates sc;
END;

SELECT application_id, lender_id, latest_version, reason_code
FROM @staleCandidates;
"
  printf 'application_id\tlender_id\tversion\tstale_reason_code\n' > "${stale_out}"
  run_sql "${DB_NAME}" "${sql_reconcile}" | tr -d '\r' >> "${stale_out}"

  log "=== [RECONCILE] Scanning audit_logs for unmasked PII / secrets ==="
  local sql_pii="
SET NOCOUNT ON;
IF OBJECT_ID(N'dbo.audit_logs', N'U') IS NOT NULL
BEGIN
  SELECT COUNT(*)
  FROM dbo.audit_logs
  WHERE details IS NOT NULL
    AND (
      (details LIKE N'%password%' AND details NOT LIKE N'%[[]REDACTED]%')
      OR (details LIKE N'%Bearer %' AND details NOT LIKE N'%Bearer [[]REDACTED]%')
      OR (details NOT LIKE N'%SHA-256=%' AND PATINDEX(N'%[^0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][^0-9]%', N' ' + details + N' ') > 0)
    );
END
ELSE
  SELECT 0;
"
  printf 'unmasked_pii_audit_rows\n' > "${pii_out}"
  run_sql "${DB_NAME}" "${sql_pii}" | tr -d '\r' >> "${pii_out}"
  log "Reconciliation artifacts written: ${stale_out}, ${pii_out}"
}

do_drill() {
  local start_epoch
  start_epoch="$(date +%s)"
  log "=== [DRILL] Starting full NFR-05 Disaster Recovery Drill ==="

  local camunda_was_running=0
  if [[ -f "${CAMUNDA_COMPOSE_FILE}" ]]; then
    if [[ -n "$(docker compose -p "${CAMUNDA_PROJECT}" -f "${CAMUNDA_COMPOSE_FILE}" ps -q --status running 2>/dev/null || true)" ]]; then
      camunda_was_running=1
    fi
  fi

  local backup_dir
  backup_dir="$(do_backup | tail -n 1)"

  log "=== [DRILL] Simulating sudden container crash (SQL Server + Camunda 8.5 if running) ==="
  docker kill "${DB_CONTAINER}" >/dev/null 2>&1 || docker stop "${DB_CONTAINER}" >/dev/null 2>&1 || true
  if [[ "${camunda_was_running}" -eq 1 ]]; then
    docker compose -p "${CAMUNDA_PROJECT}" -f "${CAMUNDA_COMPOSE_FILE}" stop >/dev/null 2>&1 || true
  fi

  log "=== [DRILL] Restarting SQL Server container ${DB_CONTAINER} ==="
  docker start "${DB_CONTAINER}" >/dev/null
  local retries=30
  until run_sql "master" "SELECT 1;" >/dev/null 2>&1; do
    retries=$((retries - 1))
    [[ ${retries} -gt 0 ]] || die "SQL Server did not become ready after restart."
    sleep 2
  done

  do_restore "${backup_dir}"

  if [[ "${camunda_was_running}" -eq 1 || "${RESTART_CAMUNDA_ON_DRILL:-0}" == "1" ]]; then
    log "=== [DRILL] Restarting Camunda 8.5 stack ==="
    docker compose -p "${CAMUNDA_PROJECT}" -f "${CAMUNDA_COMPOSE_FILE}" up -d >/dev/null 2>&1 || true
  else
    log "=== [DRILL] Camunda 8.5 stack was stopped before drill; volumes restored without cold-starting Elasticsearch/Zeebe (set RESTART_CAMUNDA_ON_DRILL=1 to force start) ==="
  fi

  do_reconcile "${backup_dir}"

  local end_epoch
  end_epoch="$(date +%s)"
  local rto_seconds=$((end_epoch - start_epoch))
  log "=== [DRILL] Completed in ${rto_seconds}s (RTO target: <= 28800s / 8h). Artifacts: ${backup_dir} ==="
  printf 'rto_seconds=%d\nbackup_dir=%s\n' "${rto_seconds}" "${backup_dir}" > "${backup_dir}/drill_metrics.txt"
}

main() {
  local mode="${1:-}"
  case "${mode}" in
    backup)
      require_env
      do_backup
      ;;
    restore)
      [[ -n "${2:-}" ]] || usage
      require_env
      do_restore "$2"
      ;;
    drill)
      require_env
      do_drill
      ;;
    *)
      usage
      ;;
  esac
}

main "$@"
