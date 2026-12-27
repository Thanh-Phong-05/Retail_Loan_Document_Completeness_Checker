import { normalizeDocType } from "../constants/statusCodes";

function guessDocTypeFromFileName(fileName = "") {
    const normalized = String(fileName)
        .normalize("NFD")
        .replace(/[\u0300-\u036f]/g, "")
        .replace(/đ/g, "d")
        .replace(/Đ/g, "d")
        .toLowerCase()
        .replace(/[\s_-]+/g, "");

    if (
        normalized.includes("cccd") ||
        normalized.includes("cmnd") ||
        normalized.includes("cancuoc")
    ) {
        return "NATIONAL_ID";
    }
    if (
        normalized.includes("hopdong") ||
        normalized.includes("hdld") ||
        normalized.includes("laodong")
    ) {
        return "LABOR_CONTRACT";
    }
    if (
        normalized.includes("saoke") ||
        normalized.includes("luong") ||
        normalized.includes("statement")
    ) {
        return "BANK_STATEMENT";
    }
    if (
        normalized.includes("dondangky") ||
        normalized.includes("dondenghi") ||
        normalized.includes("donvay") ||
        normalized.includes("loan")
    ) {
        return "LOAN_APPLICATION";
    }
    return "UNKNOWN";
}

function buildDraftFieldsForDoc(doc, dossier, docIdx) {
    const effectiveType = (() => {
        const raw = normalizeDocType(doc.reviewerOverrideDocType ?? doc.docType);
        return raw && raw !== "UNKNOWN" ? raw : guessDocTypeFromFileName(doc.fileName);
    })();

    const baseId = doc.fileId || `doc-${docIdx + 1}`;
    const pageNum = Number(doc.reviewerPageAnchor || doc.pageAnchor || 1) || 1;
    const accepted = doc.reviewerDecision === "ACCEPTED";
    const rejected = doc.reviewerDecision === "REJECTED";
    const verificationStatus = accepted
        ? "VERIFIED"
        : rejected
            ? "REJECTED"
            : "UNVERIFIED";

    const rows = [];

    if (effectiveType === "NATIONAL_ID") {
        rows.push(
            {
                fieldKey: `${baseId}_applicant_name`,
                label: "Họ và tên khách hàng",
                docType: effectiveType,
                fileId: doc.fileId,
                pageNumber: pageNum,
                confidence: 0.5,
                rawValue: dossier?.applicantName || "",
                normalizedValue: dossier?.applicantName || "",
                verifiedValue: accepted ? dossier?.applicantName || "" : "",
                verificationStatus,
                verifiedBy: doc.reviewedBy || "",
                isFallback: true,
                sourceLayer: "FALLBACK_DRAFT",
            },
            {
                fieldKey: `${baseId}_id_number`,
                label: "Số CCCD / CMND",
                docType: effectiveType,
                fileId: doc.fileId,
                pageNumber: pageNum,
                confidence: 0.5,
                rawValue: "Chờ đối chiếu trên bản PDF",
                normalizedValue: "",
                verifiedValue: "",
                verificationStatus: "UNVERIFIED",
                verifiedBy: "",
                isFallback: true,
                sourceLayer: "FALLBACK_DRAFT",
            }
        );
    } else if (effectiveType === "LABOR_CONTRACT") {
        rows.push({
            fieldKey: `${baseId}_employer_doc`,
            label: "Hợp đồng lao động (tệp đối chiếu)",
            docType: effectiveType,
            fileId: doc.fileId,
            pageNumber: pageNum,
            confidence: 0.5,
            rawValue: doc.fileName || "",
            normalizedValue: doc.fileName || "",
            verifiedValue: accepted ? doc.fileName || "" : "",
            verificationStatus,
            verifiedBy: doc.reviewedBy || "",
            isFallback: true,
            sourceLayer: "FALLBACK_DRAFT",
        });
    } else if (effectiveType === "BANK_STATEMENT") {
        rows.push({
            fieldKey: `${baseId}_statement_period`,
            label: "Sao kê lương (tệp đối chiếu)",
            docType: effectiveType,
            fileId: doc.fileId,
            pageNumber: pageNum,
            confidence: 0.5,
            rawValue: doc.fileName || "",
            normalizedValue: doc.fileName || "",
            verifiedValue: accepted ? doc.fileName || "" : "",
            verificationStatus,
            verifiedBy: doc.reviewedBy || "",
            isFallback: true,
            sourceLayer: "FALLBACK_DRAFT",
        });
    } else if (effectiveType === "LOAN_APPLICATION") {
        rows.push({
            fieldKey: `${baseId}_loan_form`,
            label: "Đơn đăng ký vay (tệp đối chiếu)",
            docType: effectiveType,
            fileId: doc.fileId,
            pageNumber: pageNum,
            confidence: 0.5,
            rawValue: doc.fileName || "",
            normalizedValue: doc.fileName || "",
            verifiedValue: accepted ? doc.fileName || "" : "",
            verificationStatus,
            verifiedBy: doc.reviewedBy || "",
            isFallback: true,
            sourceLayer: "FALLBACK_DRAFT",
        });
    } else {
        rows.push({
            fieldKey: `${baseId}_raw_doc`,
            label: `Chứng từ (${doc.fileName || baseId})`,
            docType: "UNKNOWN",
            fileId: doc.fileId,
            pageNumber: pageNum,
            confidence: 0.4,
            rawValue: doc.fileName || "",
            normalizedValue: "",
            verifiedValue: "",
            verificationStatus: "UNVERIFIED",
            verifiedBy: "",
            isFallback: true,
            sourceLayer: "FALLBACK_DRAFT",
        });
    }

    return rows;
}

export function buildFallbackThreeLayerFields(dossier) {
    const docs = Array.isArray(dossier?.documents) ? dossier.documents : [];
    if (!docs.length) return [];
    return docs.flatMap((doc, idx) => buildDraftFieldsForDoc(doc, dossier, idx));
}