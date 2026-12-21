-- Sprint 5: Ra soat PII (CCCD/CMND, SDT, Email, STK, luong, mat khau) trong dbo.AuditLogs
SELECT
    audit_log_id,
    application_id,
    action,
    created_at,
    details
FROM dbo.AuditLogs
WHERE details IS NOT NULL
  AND (
      -- Email tho (chua duoc che dang a***@domain)
      (details LIKE N'%_@_%.__%' AND details NOT LIKE N'%***@%')
      -- So dien thoai VN 10 so bat dau bang 0
      OR PATINDEX(N'%[^0-9]0[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][^0-9]%', N' ' + details + N' ') > 0
      -- CCCD (12 so) hoac CMND (9 so), bo qua chuoi SHA-256
      OR (
          details NOT LIKE N'%SHA-256=%'
          AND (
              PATINDEX(N'%[^0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][^0-9]%', N' ' + details + N' ') > 0
              OR PATINDEX(N'%[^0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][^0-9]%', N' ' + details + N' ') > 0
          )
      )
      -- Mat khau, token, STK, thong tin luong chua thay the bang [REDACTED]
      OR (details LIKE N'%password%' AND details NOT LIKE N'%[[]REDACTED]%')
      OR (details LIKE N'%mat khau%' AND details NOT LIKE N'%[[]REDACTED]%')
      OR (details LIKE N'%mật khẩu%' AND details NOT LIKE N'%[[]REDACTED]%')
      OR (details LIKE N'%Bearer %' AND details NOT LIKE N'%Bearer [[]REDACTED]%')
      OR (details LIKE N'%stk=%' AND details NOT LIKE N'%stk=[[]REDACTED]%')
      OR (details LIKE N'%luong=%' AND details NOT LIKE N'%luong=[[]REDACTED]%')
      OR (details LIKE N'%salary=%' AND details NOT LIKE N'%salary=[[]REDACTED]%')
  )
ORDER BY created_at DESC;

-- Thong ke nhanh cac su kien chan quyen CAT-03 da duoc ghi nhan vao AuditLogs
SELECT action, COUNT(*) AS total_events
FROM dbo.AuditLogs
WHERE action IN (
    'CROSS_LENDER_ACCESS_DENIED',
    'CROSS_LENDER_OR_READ_DENIED',
    'SELF_APPROVAL_DENIED',
    'EXCEPTION_DECISION_DENIED',
    'UPLOAD_ACCESS_DENIED',
    'DOCUMENT_REVIEW_DENIED',
    'ACCESS_DENIED'
)
GROUP BY action
ORDER BY total_events DESC;