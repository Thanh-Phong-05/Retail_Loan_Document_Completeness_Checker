-- Read-only triage for the active audit table. Restrict access to the underlying logs.
-- Return identifiers only. Never echo the suspected personal data in a report.
-- A masked field or SHA-256 elsewhere in the same row must not suppress another match.
DECLARE @audit sysname = CASE
    WHEN OBJECT_ID(N'dbo.audit_logs', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.AuditLogs', N'U') IS NULL THEN N'dbo.audit_logs'
    WHEN OBJECT_ID(N'dbo.AuditLogs', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.audit_logs', N'U') IS NULL THEN N'dbo.AuditLogs'
END;
IF @audit IS NULL THROW 51010, 'Expected exactly one visible dbo table: audit_logs or AuditLogs.', 1;
-- Fixed SQL fragments only. Before V2, scan every character.
DECLARE @idExpr nvarchar(64) = CASE WHEN COL_LENGTH(@audit, 'export_id') IS NULL
    THEN N'CAST(NULL AS varchar(50))' ELSE N'a.export_id' END;
DECLARE @query nvarchar(max) = N'SELECT a.audit_log_id, a.application_id, a.action, a.created_at
FROM ' + @audit + N' AS a
-- Ignore just the UUID in the server-generated prefix when the typed ID agrees.
-- The rest of the event is always scanned, including any second identifier.
CROSS APPLY (VALUES (' + @idExpr + N')) AS event_id(val)
CROSS APPLY (VALUES (LOWER(COALESCE(a.details, N'''')))) AS raw(txt)
CROSS APPLY (VALUES (CASE
    WHEN a.action = ''DOSSIER_EVIDENCE_EXPORTED''
     AND LEN(event_id.val) = 36
     AND TRY_CONVERT(uniqueidentifier, event_id.val) IS NOT NULL
     AND SUBSTRING(event_id.val, 15, 1) = ''4''
     AND LOWER(SUBSTRING(event_id.val, 20, 1)) IN (''8'',''9'',''a'',''b'')
     AND CHARINDEX(N''exportid='' + LOWER(event_id.val) + N'';dossierversion='', raw.txt) = 1
    THEN STUFF(raw.txt, 10, 36, N''[id]'')
    ELSE raw.txt END)) AS d(txt)
CROSS APPLY (VALUES (N'' '' + d.txt + N'' '')) AS p(padded)
WHERE
    d.txt LIKE N''%[^* ]@_%.__%''
    OR PATINDEX(N''%[^0-9]0'' + REPLICATE(N''[0-9]'', 9) + N''[^0-9]%'', p.padded) > 0
    OR PATINDEX(N''%[^0-9]'' + REPLICATE(N''[0-9]'', 12) + N''[^0-9]%'', p.padded) > 0
    OR PATINDEX(N''%[^0-9]'' + REPLICATE(N''[0-9]'', 9) + N''[^0-9]%'', p.padded) > 0
    OR PATINDEX(N''%[^0-9]'' + REPLICATE(N''[0-9][0-9][0-9][ -]'', 3)
                + N''[0-9][0-9][0-9][^0-9]%'', p.padded) > 0
    OR EXISTS (
        SELECT 1
        FROM (VALUES (N''password''), (N''mat khau''), (N''mật khẩu''), (N''bearer ''),
                     (N''stk=''), (N''luong=''), (N''lương=''), (N''salary=''), (N''token='')) AS labels(label)
        WHERE CHARINDEX(labels.label,
            REPLACE(REPLACE(REPLACE(REPLACE(d.txt,
                labels.label + N''=[redacted]'', N''''),
                labels.label + N'': [redacted]'', N''''),
                labels.label + N'':[redacted]'', N''''),
                labels.label + N''[redacted]'', N'''')) > 0
    )
ORDER BY a.created_at DESC;

-- Thong ke nhanh cac su kien chan quyen CAT-03 da duoc ghi nhan vao AuditLogs
SELECT action, COUNT(*) AS total_events
FROM ' + @audit + N'
WHERE action IN (
    ''CROSS_LENDER_ACCESS_DENIED'',
    ''CROSS_LENDER_OR_READ_DENIED'',
    ''SELF_APPROVAL_DENIED'',
    ''EXCEPTION_DECISION_DENIED'',
    ''UPLOAD_ACCESS_DENIED'',
    ''DOCUMENT_REVIEW_DENIED'',
    ''ACCESS_DENIED''
)
GROUP BY action
ORDER BY total_events DESC;';
EXEC sys.sp_executesql @query;
