# BẢNG QUY ƯỚC MÃ CHUẨN HỆ THỐNG (`System_Status_Codes.md`)
**Phiên bản tài liệu:** 2.0 (Tương thích Camunda 8.5 — Bổ sung luồng `STALE`, mã nguyên nhân vô hiệu hóa & mở lại rà soát)  
**Dự án:** Retail Loan Document Completeness Checker (BANK-AI-07)  
**Mã Jira:** UNIT02-27 (Thuộc Epic/US: UNIT02-19 / [US-102]) & Luồng STALE / Reopen Review  
**Phạm vi áp dụng:** Đồng bộ từ khóa tiếng Anh cố định giữa các team **AI/OCR**, **Backend**, **Camunda 8.5 Workflow/DMN** và **Frontend**.

---

## 1. Mã phân loại 4 nhóm giấy tờ (`documentClass`)
Sử dụng trong đầu ra của module AI Classifier (`classifier.py`), cột `document_type` trong Database và điều kiện kiểm tra trên DMN:

| Mã quy ước (`documentClass`) | Tên tiếng Việt | Quy tắc nhận diện & Yêu cầu nghiệp vụ |
| :--- | :--- | :--- |
| `NATIONAL_ID` | Căn cước công dân / CMND | Bắt buộc đầy đủ cả 2 mặt trước và mặt sau, rõ nét, không rách góc. |
| `LABOR_CONTRACT` | Hợp đồng lao động | Còn thời hạn hiệu lực tại thời điểm nộp, có đầy đủ dấu mộc đỏ và chữ ký công ty. |
| `BANK_STATEMENT` | Sao kê lương ngân hàng | Đủ kỳ sao kê **03 tháng gần nhất** tính đến ngày nộp hồ sơ. |
| `LOAN_APPLICATION` | Đơn đề nghị vay vốn | Điền đầy đủ các trường thông tin bắt buộc và có chữ ký người vay ở trang cuối. |
| `UNKNOWN` | Chưa xác định | Không có đủ bằng chứng để gán vào một trong bốn nhóm; yêu cầu rà soát thủ công. |

---

## 2. Mã trạng thái từng tệp chứng từ (`fileStatus`)
Sử dụng để gắn nhãn kết quả kiểm tra từng file/trang tài liệu sau khi qua bước AI/OCR:

| Mã trạng thái (`fileStatus`) | Mức độ | Mô tả chi tiết điều kiện | Hành động xử lý của hệ thống |
| :--- | :--- | :--- | :--- |
| `VALID` | Đạt chuẩn | Chứng từ hợp lệ, đầy đủ nội dung, hình ảnh rõ nét đạt ngưỡng tin cậy. | Cho phép đi tiếp qua bước tổng hợp đánh giá DMN. |
| `MISSING_BACK_SIDE` | Lỗi thiếu | Thiếu ảnh chụp mặt sau của CCCD/CMND (`is_complete = false`). | Đánh dấu thiếu thành phần giấy tờ -> đẩy về `INCOMPLETE`. |
| `PERIOD_GAP` | Lỗi thiếu | Sao kê lương bị khuyết kỳ hạn, không đủ 03 tháng liên tiếp gần nhất. | Đánh dấu thiếu thành phần giấy tờ -> đẩy về `INCOMPLETE`. |
| `BLURRY` | Cảnh báo | Ảnh chụp bị mờ, lóa sáng, nghiêng lệch khiến AI không đọc chắc chắn nội dung. | Gắn cờ `needsReview = true` -> đẩy sang `REVIEW_NEEDED`. |
| `MISSING_SIGNATURE` | Cảnh báo | Thiếu chữ ký người vay (trên Đơn vay) hoặc thiếu dấu mộc/chữ ký công ty (trên HĐLĐ). | Gắn cờ `needsReview = true` -> đẩy sang `REVIEW_NEEDED`. |
| `PENDING` | Đang xử lý | Phân tích tài liệu chưa hoàn tất. | Giữ trạng thái chờ xử lý; không xem là hợp lệ. |
| `UNKNOWN` | Chưa xác định | Checker trả trạng thái không được hỗ trợ hoặc không đủ dữ liệu để kết luận. | Yêu cầu rà soát thủ công; không xem là hợp lệ. |

---

## 3. Mã tổng kết trạng thái hồ sơ (`completenessStatus`)
Sử dụng làm đầu ra của bảng quyết định DMN (`workflow/retail_loan_completeness.dmn`, Decision ID: `loan_completeness_decision`), trạng thái lưu trên bảng `Applications` (`completeness_status`) và hiển thị trên Dashboard / Review Workspace Frontend:

| Mã tổng kết (`completenessStatus`) | Trạng thái hiển thị | Điều kiện kích hoạt | Luồng xử lý tiếp theo |
| :--- | :--- | :--- | :--- |
| `INCOMPLETE` | Hồ sơ chưa đầy đủ | Thiếu ít nhất 1 trong 4 nhóm giấy tờ hoặc phát sinh lỗi `MISSING_BACK_SIDE`, `PERIOD_GAP`. | Kích hoạt luồng thông báo yêu cầu khách hàng bổ sung chứng từ (tạo phiên bản mới). |
| `REVIEW_NEEDED` | Cần cán bộ rà soát | Có trang `UNKNOWN` cần phân loại thủ công trước khi kết luận nhóm giấy tờ nào còn thiếu, hoặc đủ 4 nhóm nhưng có cảnh báo cần rà soát, hoặc hồ sơ vừa được mở lại từ `STALE`. Lỗi thiếu chứng từ xác định như `MISSING_BACK_SIDE` hoặc `PERIOD_GAP` vẫn ưu tiên `INCOMPLETE`. | Kiểm tra trên màn hình Review Workspace. Chặn bàn giao khi chưa giải quyết đủ yêu cầu bắt buộc. |
| `READY_FOR_CREDIT_REVIEW` | Sẵn sàng thẩm định tín dụng | Toàn bộ 4 nhóm chứng từ đều đạt `VALID`, không có sự kiện `STALE` và đã được Cán bộ tín dụng bấm nút **"Xác nhận"** bàn giao (Controlled Handoff). | Ghi nhận quyết định bất biến vào bảng `DecisionHistory` và nhật ký `AuditLogs`, cho phép xuất bàn giao sang bộ phận Thẩm định tín dụng. |
| `STALE` | Mất hiệu lực (Cần rà soát lại) | Hồ sơ đang ở trạng thái `READY_FOR_CREDIT_REVIEW` nhưng phát sinh **1 trong 5 sự kiện thay đổi** (xem Mục 4). | 1) Giữ nguyên bản ghi quyết định cũ ở chế độ **chỉ đọc** trong `DecisionHistory` & `AuditLogs`; 2) Chuyển trạng thái hiện hành sang `STALE` kèm mã nguyên nhân & thời điểm; 3) **Khóa nút xác nhận/xuất bàn giao cũ**; 4) Tạo lại tác vụ thẩm định (`Staff Review`) trên Camunda 8.5 gắn phiên bản hồ sơ mới nhất. |

---

## 4. Mã nguyên nhân vô hiệu hóa trạng thái sẵn sàng (`staleReasonCode`) — Mới ở v2.0
Mọi sự kiện làm mất hiệu lực quyết định `READY_FOR_CREDIT_REVIEW` bắt buộc phải đi kèm chính xác 1 trong 5 mã quy ước dưới đây. Các mã này được dùng đồng bộ trên **DMN (`staleReasonCode`)**, **Backend (`StaleReasonCode`)**, **Database (`Applications`, `DecisionHistory`, `AuditLogs`)** và **Frontend**:

| STT | Mã nguyên nhân (`staleReasonCode`) | Nhãn hiển thị (VN) | Sự kiện kích hoạt | Hành động bắt buộc |
| :---: | :--- | :--- | :--- | :--- |
| 1 | `FILE_ADDED_OR_REPLACED` | Tệp chứng từ bị thêm mới / thay thế | Khách hàng hoặc cán bộ tải lên tệp mới hoặc thay thế tệp chứng từ sau khi hồ sơ đã chốt `READY_FOR_CREDIT_REVIEW` (VD: nộp lại Hợp đồng lao động mới). | Chuyển `STALE`, ghi rõ nhóm chứng từ bị ảnh hưởng (`affectedDocumentTypes`), chạy lại OCR/DMN & mở lại tác vụ rà soát trên Camunda 8.5. |
| 2 | `MANIFEST_CHANGED` | Danh mục tệp hồ sơ (Manifest) thay đổi | Tập tệp thuộc phiên bản hồ sơ (`manifestHash`) bị thay đổi (thêm/xóa/thay đổi cấu trúc tệp so với bản chụp đã thẩm định). | Chuyển `STALE`, khóa bàn giao cũ, yêu cầu đối chiếu lại toàn bộ danh mục tệp của phiên bản mới nhất. |
| 3 | `CONTEXT_CHANGED` | Ngữ cảnh / dữ liệu đầu vào hồ sơ thay đổi | Dữ liệu đầu vào trọng yếu của hồ sơ (`contextVersion`: gói vay `productType`, thông tin khách hàng, hạn mức, kỳ hạn...) thay đổi sau khi đã chốt sẵn sàng. | Chuyển `STALE`, khóa bàn giao cũ, yêu cầu cán bộ đối chiếu lại thông tin hồ sơ với chứng từ gốc. |
| 4 | `POLICY_VERSION_CHANGED` | Phiên bản quy định / bảng luật DMN thay đổi | Phiên bản chính sách tín dụng, danh mục chứng từ bắt buộc hoặc bảng luật `retail_loan_completeness.dmn` vừa được nâng cấp. | Chuyển `STALE`, yêu cầu đánh giá lại hồ sơ theo phiên bản quy định mới nhất trước khi bàn giao. |
| 5 | `EVIDENCE_OR_EXCEPTION_EXPIRED` | Chứng từ hoặc phê duyệt ngoại lệ hết hạn | Bằng chứng/chứng từ trong hồ sơ quá hạn hiệu lực (`evidenceValidUntil`, VD: HĐLĐ/CCCD hết hạn, sao kê quá 03 tháng) hoặc ngoại lệ được phê duyệt đã hết hạn (`ExceptionState.EXPIRED`). | Chuyển `STALE`, hiển thị rõ chứng từ/ngoại lệ hết hạn, yêu cầu cập nhật hoặc phê duyệt lại trước khi chốt. |

> **Lưu ý tích hợp Camunda 8.5 (BPMN v4 & DMN `workflow/retail_loan_completeness.dmn`):**  
> - Output chuẩn của bảng quyết định DMN là **`completenessDecision`** (tương thích với `resultVariable` trên BPMN v4).  
> - Quy tắc `DecisionRule_Stale` nằm ở **vị trí đầu tiên** trong bảng quyết định có `hitPolicy="FIRST"`.  
> - Khi `staleReasonCode` thuộc 1 trong 5 mã trên, DMN luôn trả `completenessDecision = "STALE"`.  
> - Sự kiện mở lại rà soát từ trạng thái `STALE` phát message Camunda 8.5 tên **`MSG_DOSSIER_STALE_REOPEN`** với **`correlationKey = applicationId`** để kích hoạt lại tác vụ `Staff Review`.  
> - Các biến rẽ nhánh & ngoại lệ chuẩn trên BPMN v4: `decision` / `reviewAction` (nhánh rà soát cán bộ), `exceptionDecision` / `exceptionAction` (nhánh phê duyệt/từ chối ngoại lệ).  
> - Khi không có sự kiện STALE (`staleReasonCode` là `null`, `""`, hoặc `"NONE"`), DMN bỏ qua `DecisionRule_Stale` và đánh giá tiếp các luật kiểm tra 4 nhóm giấy tờ như cũ (tương thích ngược hoàn toàn).

---

## 5. Quy tắc vận hành STALE, Lịch sử bất biến & Mở lại rà soát

### 5.1 Quy tắc bất biến lịch sử quyết định (Immutable Read-Only History), `lenderId` & 6 mã `decisionType`
- Mọi quyết định lưu trong bảng `DecisionHistory` và `AuditLogs` ở chế độ **chỉ đọc (append-only)**: **cấm `UPDATE` và cấm `DELETE`** trên các bản ghi lịch sử quyết định đã ký.
- Mỗi bản ghi `DecisionHistory` gắn cột **`lenderId`** (phục vụ phân quyền đa tổ chức / multi-tenant) và 1 trong **6 mã `decisionType` chuẩn hóa**:

| Mã `decisionType` | Ý nghĩa nghiệp vụ |
| :--- | :--- |
| `SNAPSHOT_VERIFIED` | Xác nhận bản chụp hồ sơ đạt chuẩn (`READY_FOR_CREDIT_REVIEW`). |
| `EXCEPTION_REQUESTED` | Gửi yêu cầu phê duyệt ngoại lệ cho chứng từ/quy tắc. |
| `EXCEPTION_APPROVED` | Phê duyệt ngoại lệ (`exceptionDecision` / `exceptionAction`). |
| `EXCEPTION_REJECTED` | Từ chối ngoại lệ (`exceptionDecision` / `exceptionAction`). |
| `MARKED_STALE` | Vô hiệu hóa trạng thái sẵn sàng sang `STALE` kèm 1 trong 5 `staleReasonCode`. |
| `REOPENED` | Cán bộ xác nhận phần bị ảnh hưởng và mở lại lượt rà soát (`STALE` -> `REVIEW_NEEDED`). |

- Khi xảy ra sự kiện STALE, hệ thống **chèn thêm** một bản ghi mới (`decisionType = "MARKED_STALE"`, `decisionStatus = "STALE"`, kèm `lenderId`, `previousDecisionId`, `staleReasonCode`, `affectedDocumentTypes`, `decidedAt`) và giữ nguyên tuyệt đối bản ghi `SNAPSHOT_VERIFIED` trước đó.
- Luồng upload/thay thế chứng từ gọi hàm trigger tách biệt **`DossierStaleService.triggerFileAddedOrReplaced(...)`** để tự động kích hoạt `FILE_ADDED_OR_REPLACED` và phát message `MSG_DOSSIER_STALE_REOPEN`.

### 5.2 Kịch bản chuẩn minh họa (`APP-2026-007`)
1. **09:00 sáng:** Cán bộ chốt hồ sơ `APP-2026-007` (v1) đạt chuẩn -> `completenessStatus = READY_FOR_CREDIT_REVIEW`, tạo bản ghi lịch sử quyết định bất biến #1 (`READY_FOR_CREDIT_REVIEW`, 09:00).
2. **10:30 sáng:** Khách hàng nộp thay thế bản **Hợp đồng lao động** mới (v2) hoặc hệ thống phát sự kiện `POST /api/v1/dossiers/APP-2026-007/invalidate` với `staleReasonCode = "FILE_ADDED_OR_REPLACED"`, `affectedDocumentTypes = ["LABOR_CONTRACT"]`.
3. **Phản ứng tức thời của hệ thống:**
   - Giữ nguyên bản ghi duyệt lúc 09:00 trong `DecisionHistory` và `AuditLogs` (chỉ đọc).
   - Ghi nhận bản ghi `STALE` mới lúc 10:30 kèm nguyên nhân `FILE_ADDED_OR_REPLACED`.
   - Chuyển `Applications.completeness_status` sang `STALE`, bật cờ `reopenRequiredConfirmation = true`.
   - **Khóa nút xác nhận/xuất bàn giao cũ** (cả trên UI và chặn tại API `POST /confirm` với mã lỗi `409 DOSSIER_STALE_RECONFIRM_REQUIRED`).
   - Mở lại lượt rà soát mới gắn phiên bản hồ sơ mới nhất và tạo lại tác vụ thẩm định trên Camunda 8.5.
4. **Mở lại rà soát & Chốt lại:** Cán bộ kiểm tra rõ nguyên nhân & thời điểm gây STALE, xác nhận đã rà soát phần bị ảnh hưởng (`LABOR_CONTRACT`) qua `POST /api/v1/dossiers/APP-2026-007/reopen-review` -> trạng thái chuyển sang `REVIEW_NEEDED` -> sau khi đủ 4/4 chứng từ `VALID`, cán bộ bấm xác nhận chốt lại `READY_FOR_CREDIT_REVIEW` cho phiên bản mới nhất.

### 5.3 Các API liên quan đến STALE & Lịch sử quyết định
- `POST /api/v1/dossiers/{applicationId}/invalidate` — Vô hiệu hóa trạng thái `READY_FOR_CREDIT_REVIEW` sang `STALE` theo 1 trong 5 `staleReasonCode` (hỗ trợ tùy chọn `lenderId`).
- `POST /api/v1/dossiers/{applicationId}/reopen-review` — Cán bộ xác nhận đã kiểm tra phần bị ảnh hưởng và mở lại lượt rà soát (`STALE` -> `REVIEW_NEEDED`).
- `GET /api/v1/dossiers/{applicationId}/decision-history?lenderId=...` — Lấy danh sách lịch sử quyết định bất biến (chế độ chỉ đọc, hỗ trợ lọc theo `lenderId`).

---

## 6. Ví dụ JSON chuẩn hóa trao đổi giữa các Service

### 6.1 JSON Hồ sơ ở trạng thái `STALE` (Backend -> Frontend)
```json
{
  "applicationId": "APP-2026-007",
  "productType": "UNSECURED_SALARIED_LOAN",
  "applicantName": "Nguyễn Văn A",
  "submissionDate": "2026-12-15",
  "version": 2,
  "versionCreatedAt": "2026-12-15T03:30:00Z",
  "completenessStatus": "STALE",
  "staleReasonCode": "FILE_ADDED_OR_REPLACED",
  "staleReasonDetail": "Khách hàng nộp thay thế bản Hợp đồng lao động mới lúc 10:30.",
  "staleAt": "2026-12-15T03:30:00Z",
  "affectedDocumentTypes": ["LABOR_CONTRACT"],
  "reopenRequiredConfirmation": true,
  "documents": [
    {
      "fileId": "FILE-007-V2-LC",
      "docType": "LABOR_CONTRACT",
      "fileName": "2_HopDongLaoDong_Moi_NguyenVanA.pdf",
      "status": "PENDING",
      "missingPeriod": null,
      "pageAnchor": 1,
      "reason": "Chứng từ mới thay thế — cần rà soát lại."
    }
  ],
  "decisionHistory": [
    {
      "decisionId": "dec-1030-stale",
      "applicationId": "APP-2026-007",
      "lenderId": "DEFAULT_LENDER",
      "dossierVersion": 2,
      "decisionType": "MARKED_STALE",
      "decisionStatus": "STALE",
      "decidedBy": "system",
      "reviewerName": "Hệ thống kiểm soát thay đổi",
      "staleReasonCode": "FILE_ADDED_OR_REPLACED",
      "affectedDocumentTypes": ["LABOR_CONTRACT"],
      "note": "Khách hàng nộp thay thế bản Hợp đồng lao động mới lúc 10:30.",
      "previousDecisionId": "dec-0900-ready",
      "decidedAt": "2026-12-15T03:30:00Z",
      "readOnly": true
    },
    {
      "decisionId": "dec-0900-ready",
      "applicationId": "APP-2026-007",
      "lenderId": "DEFAULT_LENDER",
      "dossierVersion": 1,
      "decisionType": "SNAPSHOT_VERIFIED",
      "decisionStatus": "READY_FOR_CREDIT_REVIEW",
      "decidedBy": "officer",
      "reviewerName": "Đặng Khánh Hợp",
      "staleReasonCode": null,
      "affectedDocumentTypes": [],
      "note": "Chốt hồ sơ APP-2026-007 đạt chuẩn lúc 09:00.",
      "previousDecisionId": null,
      "decidedAt": "2026-12-15T02:00:00Z",
      "readOnly": true
    }
  ]
}
```

### 6.2 JSON response của FastAPI OCR
`POST /api/ai/analyze` và `POST /api/ai/analyze-upload` trả cùng cấu trúc. `fileStatus`
chỉ nhận các mã trong Mục 2; `documentClass` chỉ nhận bốn loại giấy tờ hoặc
`UNKNOWN`. `pageAnchor` là số trang bắt đầu từ 1; các trường không áp dụng như
`missingPeriod` có giá trị `null`.

```json
{
  "applicationId": "APP-2026-001",
  "dossierVersion": 1,
  "results": [
    {
      "fileId": "FILE001",
      "fileName": "statement.pdf",
      "sha256": "abc123",
      "fileStatus": "PERIOD_GAP",
      "missingPeriod": "08/2026",
      "pageAnchor": 1,
      "reason": "Sao kê lương bị thiếu kỳ 08/2026.",
      "pages": [
        {
          "pageAnchor": 1,
          "documentClass": "BANK_STATEMENT",
          "confidence": 0.91,
          "matchedKeywords": ["sao ke", "tai khoan"],
          "ocrUsed": false,
          "needsReview": false
        }
      ],
      "error": null
    }
  ]
}
```
