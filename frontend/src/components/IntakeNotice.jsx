import { hasBlockedInput } from "../services/intakeInventory";

const reasons = {
  BATCH_TIMEOUT: "Lô chưa được lưu do quá thời gian xử lý. Hãy thử lại.",
  SCAN_UNAVAILABLE: "Chưa có kết quả quét. Hãy gửi lại khi dịch vụ hoạt động.",
  SCAN_REJECTED: "Bộ quét phát hiện nguy cơ. Hãy chọn bản an toàn khác.",
  ENCRYPTED: "PDF có mật khẩu. Vui lòng nộp bản đã mở khóa.",
  INVALID_FORMAT: "Định dạng không được hỗ trợ.",
  FILE_TOO_LARGE: "Tệp vượt quá 20 MiB.",
  PDF_READ_ERROR: "Không đọc được PDF.",
  UNSAFE_PDF: "PDF có nội dung không an toàn hoặc liên kết ngoài.",
  DOCUMENT_READ_ERROR: "Không thể xác minh cấu trúc tệp.",
  IMAGE_TOO_LARGE: "Ảnh vượt giới hạn kích thước.",
  INVALID_DOCUMENT: "Nội dung tệp không hợp lệ.",
};

export function intakeFailureMessage(problem) {
  if (Array.isArray(problem?.items) && problem.items.length) {
    return "Chưa lưu hồ sơ. " + problem.items.map((item) =>
      item.clientFileId + " · " + (reasons[item.reasonCode] || "Cần kiểm tra lại tệp.")
    ).join(" ");
  }
  return reasons[problem?.reasonCode];
}

export default function IntakeNotice({ dossier }) {
  if (!hasBlockedInput(dossier)) return null;
  const { declaredCount, receivedCount, items } = dossier.inventory;
  return (
    <section role="status" className="rounded-xl border border-amber-300 bg-amber-50 p-4 text-sm text-amber-950">
      <strong>Đã nhận {receivedCount}/{declaredCount} tệp · {declaredCount - receivedCount} tệp bị chặn</strong>
      <ul className="my-2 list-disc pl-5">
        {items.filter((item) => item.state !== "RECEIVED").map((item) => (
          <li key={item.clientFileId}>
            {item.state === "QUARANTINED" && <strong>Đã cách ly · </strong>}
            {item.clientFileId} ({item.source === "CLIENT" ? "trình duyệt" : "máy chủ"}) · {reasons[item.reasonCode] || "Cần kiểm tra lại tệp."}
          </li>
        ))}
      </ul>
      <p>Hồ sơ chưa đủ tệp để xử lý. Khi đã khắc phục, hãy gửi lại cả bộ chứng từ trong phiên bản mới.</p>
    </section>
  );
}
