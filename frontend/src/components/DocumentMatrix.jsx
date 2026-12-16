import { REQUIRED_DOC_ORDER } from "../constants/statusCodes";

const SLOT_LABELS = {
  NATIONAL_ID: "CCCD 2 mặt",
  LABOR_CONTRACT: "Hợp đồng LĐ",
  BANK_STATEMENT: "Sao kê 3 tháng",
  LOAN_APPLICATION: "Đơn vay vốn",
};

function normalizeType(docType) {
  const value = String(docType || "").trim().toUpperCase();
  return value === "INCOME_PROOF" ? "BANK_STATEMENT" : value;
}

function getSlotStatus(docs, typeCode) {
  const matched = (docs || []).find((d) => normalizeType(d?.docType) === typeCode);
  if (!matched) return "MISSING";
  const st = String(matched?.aiStatus || matched?.status || "").trim().toUpperCase();
  if (!st || st === "PENDING") return "PENDING";
  if (st === "VALID" || st === "COMPLETE" || st === "OK") return "VALID";
  if (
    st === "BLURRY" ||
    st === "MISSING_SIGNATURE" ||
    st === "REVIEW_NEEDED" ||
    st === "UNKNOWN" ||
    st === "UNREADABLE"
  ) {
    return "WARN";
  }
  return "ERROR";
}

function getSummaryError(dossier) {
  const docs = dossier?.documents || [];
  if (dossier?.completenessStatus === "READY_FOR_CREDIT_REVIEW") {
    return `Đủ ${Math.min(4, docs.length || 4)}/4 chứng từ hợp lệ`;
  }
  const hasPending = docs.some((d) => {
    const st = String(d?.aiStatus || d?.status || "").trim().toUpperCase();
    return !st || st === "PENDING";
  });
  for (const typeCode of REQUIRED_DOC_ORDER) {
    const matched = docs.find((d) => normalizeType(d?.docType) === typeCode);
    if (!matched) {
      if (hasPending) return "Đang kiểm tra và phân loại chứng từ";
      return `Thiếu ${SLOT_LABELS[typeCode]}`;
    }
    const st = String(matched?.aiStatus || matched?.status || "").trim().toUpperCase();
    if (!st || st === "PENDING") {
      return "Đang kiểm tra và phân loại chứng từ";
    }
    if (st !== "VALID" && st !== "COMPLETE" && st !== "OK") {
      if (matched.reason) return matched.reason;
      const pageTxt = matched.pageAnchor ? ` · Trang ${matched.pageAnchor}` : "";
      return `${SLOT_LABELS[typeCode]}: ${st}${pageTxt}`;
    }
  }
  return dossier?.summaryReason || "Đang kiểm tra hồ sơ";
}

export default function DocumentMatrix({ dossier }) {
  const docs = dossier?.documents || [];
  const slots = REQUIRED_DOC_ORDER.map((typeCode) => ({
    typeCode,
    label: SLOT_LABELS[typeCode],
    status: getSlotStatus(docs, typeCode),
  }));
  const summary = getSummaryError(dossier);
  const st = dossier?.completenessStatus;

  return (
    <div>
      <div className="flex items-center gap-1.5">
        {slots.map((slot) => {
          const barColor =
            slot.status === "VALID"
              ? "bg-emerald-500"
              : slot.status === "PENDING"
              ? "bg-slate-300"
              : slot.status === "WARN"
              ? "bg-amber-400"
              : "bg-rose-500";
          return (
            <span
              key={slot.typeCode}
              title={`${slot.label}: ${
                slot.status === "VALID"
                  ? "Đạt"
                  : slot.status === "PENDING"
                  ? "Đang kiểm tra"
                  : slot.status === "WARN"
                  ? "Cần rà soát / Mờ"
                  : "Thiếu / Lỗi"
              }`}
              className={`h-2 w-6 rounded-sm ${barColor}`}
            />
          );
        })}
      </div>
      <div
        className={`text-[11px] mt-1.5 truncate max-w-[290px] ${
          st === "INCOMPLETE"
            ? "text-rose-600 font-medium"
            : st === "REVIEW_NEEDED"
            ? "text-amber-700 font-medium"
            : "text-slate-500"
        }`}
        title={summary}
      >
        {summary}
      </div>
    </div>
  );
}
