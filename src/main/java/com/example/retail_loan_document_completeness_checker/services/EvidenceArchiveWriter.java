package com.example.retail_loan_document_completeness_checker.services;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Component
class EvidenceArchiveWriter {
    private static final String WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String DOCX_TYPES = """
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Override PartName="/word/document.xml"
                        ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
            """;
    private static final String DOCX_RELATIONSHIPS = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1"
                            Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"
                            Target="word/document.xml"/>
            </Relationships>
            """;

    private final JsonMapper mapper;

    EvidenceArchiveWriter(JsonMapper mapper) {
        this.mapper = mapper;
    }

    byte[] write(EvidenceExportSnapshot snapshot) throws IOException {
        ByteArrayOutputStream contents = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(contents)) {
            var payloads = new java.util.LinkedHashMap<String,byte[]>();
            payloads.put("evidence.json", mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(snapshot));
            payloads.put("evidence.csv", csv(snapshot));
            payloads.put("report.docx", docx(snapshot));
            var manifest = (tools.jackson.databind.node.ObjectNode) mapper.valueToTree(snapshot.manifest());
            // Only the outer manifest carries checksums, avoiding a circular hash of evidence.json.
            var hashes = manifest.putObject("sha256");
            for (var part : payloads.entrySet()) {
                hashes.put(part.getKey(), sha256(part.getValue()));
            }
            entry(zip, "manifest.json", mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
            for (var part : payloads.entrySet()) entry(zip, part.getKey(), part.getValue());
        } catch (JacksonException | XMLStreamException e) {
            throw new IOException("Cannot serialize the evidence snapshot", e);
        }
        return contents.toByteArray();
    }

    private static String sha256(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] csv(EvidenceExportSnapshot snapshot) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        appendRow(csv, "applicationId", "dossierVersion", "fileId", "contentType", "fileSizeBytes", "sha256",
                "pageCount", "sourcePage", "machineDocType", "machineStatus",
                "reviewerDocType", "reviewerDecision", "reviewedAt");
        for (var file : snapshot.documents()) {
            appendRow(csv, snapshot.scope().applicationId(), snapshot.scope().dossierVersion(), file.fileId(),
                    file.contentType(), file.fileSizeBytes(), file.sha256(), file.pageCount(), file.sourcePage(),
                    file.machineDocType(), file.machineStatus(), file.reviewerDocType(), file.reviewerDecision(),
                    file.reviewedAt());
        }
        return utf8(csv.toString());
    }

    private static void appendRow(StringBuilder csv, Object... values) {
        StringJoiner row = new StringJoiner(",");
        for (Object value : values) {
            row.add(csvCell(value));
        }
        csv.append(row).append("\r\n");
    }

    static String csvCell(Object value) {
        String text = Objects.toString(value, "");
        if (value instanceof CharSequence && needsTextPrefix(text)) {
            // A visible text prefix remains present when the sheet is saved as CSV again.
            text = "text: " + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private static boolean needsTextPrefix(String text) {
        for (int offset = 0; offset < text.length();) {
            int codePoint = text.codePointAt(offset);
            if ("\t\r\n'=+-@＝＋－＠".indexOf(codePoint) >= 0) {
                return true;
            }
            if (!Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)
                    && !Character.isISOControl(codePoint) && Character.getType(codePoint) != Character.FORMAT) {
                return false;
            }
            offset += Character.charCount(codePoint);
        }
        return false;
    }

    private byte[] docx(EvidenceExportSnapshot snapshot) throws IOException, XMLStreamException {
        ByteArrayOutputStream contents = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(contents)) {
            entry(zip, "[Content_Types].xml", utf8(DOCX_TYPES));
            entry(zip, "_rels/.rels", utf8(DOCX_RELATIONSHIPS));
            entry(zip, "word/document.xml", documentXml(snapshot));
        }
        return contents.toByteArray();
    }

    private byte[] documentXml(EvidenceExportSnapshot snapshot) throws XMLStreamException {
        ByteArrayOutputStream contents = new ByteArrayOutputStream();
        XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(contents, "UTF-8");
        try {
            xml.writeStartDocument("UTF-8", "1.0");
            xml.writeStartElement("w", "document", WORD_NS);
            xml.writeNamespace("w", WORD_NS);
            xml.writeStartElement("w", "body", WORD_NS);
            writeReport(xml, snapshot);
            xml.writeEndElement();
            xml.writeEndElement();
            xml.writeEndDocument();
        } finally {
            xml.close();
        }
        return contents.toByteArray();
    }

    private void writeReport(XMLStreamWriter xml, EvidenceExportSnapshot snapshot) throws XMLStreamException {
        var scope = snapshot.scope();
        paragraph(xml, "BIÊN BẢN KIỂM TRA TÍNH ĐẦY ĐỦ HỒ SƠ", true);
        paragraph(xml, "Hồ sơ " + scope.applicationId() + " · Phiên bản " + scope.dossierVersion(), true);
        paragraph(xml, "Mã bản xuất " + snapshot.exportMetadata().exportId(), false);
        paragraph(xml, "Thời điểm xuất (UTC) " + snapshot.exportMetadata().exportedAt(), false);
        paragraph(xml, "Phân loại lưu giữ " + display(snapshot.manifest().retention_class())
                + " · Trạng thái " + display(snapshot.manifest().deletion_or_hold_state()), false);
        paragraph(xml, "Ngày tạo phiên bản (UTC) " + display(scope.versionCreatedAt()), false);
        paragraph(xml, "Phiên bản chính sách khi tiếp nhận " + display(scope.policyVersion()), false);
        if (scope.policyVersion() == null) {
            paragraph(xml, "Chưa có đối chiếu chính sách và mã yêu cầu cho phiên bản hồ sơ này.", true);
        }
        if (scope.snapshotId() != null) {
            paragraph(xml, "Mã bản niêm phong " + scope.snapshotId(), false);
            paragraph(xml, "Thời điểm niêm phong (UTC) " + scope.sealedAt(), false);
            paragraph(xml, "SHA-256 bản niêm phong " + scope.snapshotSha256(), false);
        } else {
            paragraph(xml, "Chưa ghi nhận bản niêm phong đã xác minh.", false);
        }
        if (scope.currentVersion()) {
            paragraph(xml, "Trạng thái hồ sơ lúc xuất " + display(scope.completenessStatus()), false);
            if (Boolean.TRUE.equals(scope.readinessStale())) {
                paragraph(xml, "STALE · Kết quả đã xác nhận cần được rà soát lại.", true);
            }
        } else {
            paragraph(xml, "Phiên bản lịch sử. Trạng thái hồ sơ hiện tại không áp dụng cho phiên bản này.", false);
        }
        paragraph(xml, "Tài liệu (" + snapshot.documents().size() + ")", true);
        for (var file : snapshot.documents()) {
            paragraph(xml, file.fileId() + " · " + display(file.machineDocType())
                    + " · Trang nguồn " + display(file.sourcePage()) + " / " + display(file.pageCount()), false);
            paragraph(xml, "SHA-256 " + display(file.sha256()), false);
            if ("PERIOD_GAP".equals(file.machineStatus()) && file.missingPeriod() != null) {
                paragraph(xml, "Kỳ sao kê còn thiếu theo kết quả máy " + file.missingPeriod(), false);
            }
            paragraph(xml, "Kết quả máy " + display(file.machineStatus()) + " · Quyết định cán bộ "
                    + display(file.reviewerDecision()) + " · Loại do cán bộ cập nhật "
                    + display(file.reviewerDocType()), false);
            paragraph(xml, "Mã yêu cầu " + display(file.requirementId()) + " · Trang nguồn (cần đăng nhập) "
                    + display(file.sourcePageLink()), false);
            if (file.reviewerDecision() == null) {
                paragraph(xml, "Chưa có quyết định của cán bộ.", false);
            } else {
                paragraph(xml, "Thời điểm rà soát (UTC) " + display(file.reviewedAt())
                        + " · Mã nhật ký rà soát " + display(file.reviewAuditId()), false);
            }
            if (file.reviewerPageAnchor() != null) {
                paragraph(xml, "Trang do cán bộ chọn " + file.reviewerPageAnchor()
                        + " · Trang do máy đề xuất " + display(file.machinePageAnchor()), false);
            }
            for (var page : file.pages()) {
                if (page.needsReview()) {
                    paragraph(xml, "Trang " + page.number() + " · " + page.finding()
                            + " · Kết quả máy cần rà soát", false);
                    paragraph(xml, "Đối chiếu trang " + page.number() + " · " + display(page.sourcePageLink()), false);
                }
            }
        }
        paragraph(xml, "Ngoại lệ (" + snapshot.exceptions().size() + ")", true);
        for (var waiver : snapshot.exceptions()) {
            paragraph(xml, waiver.exceptionId() + " · " + display(waiver.documentType()) + " · "
                    + display(waiver.recordedStatus()) + " · Hết hạn (UTC) " + display(waiver.expiresAt()), false);
        }
        paragraph(xml, "Xác nhận và dấu vết kiểm toán", true);
        for (var operation : snapshot.confirmations()) {
            paragraph(xml, operation.operationId() + " · " + display(operation.state())
                    + " · Cập nhật (UTC) " + display(operation.updatedAt()), false);
        }
        for (var audit : snapshot.auditTrail()) {
            paragraph(xml, audit.auditLogId() + " · " + audit.action() + " · " + display(audit.createdAt()), false);
        }
        paragraph(xml, snapshot.exportMetadata().disclaimer(), false);
    }

    private static void paragraph(XMLStreamWriter xml, String text, boolean bold) throws XMLStreamException {
        xml.writeStartElement("w", "p", WORD_NS);
        xml.writeStartElement("w", "pPr", WORD_NS);
        xml.writeEmptyElement("w", "spacing", WORD_NS);
        xml.writeAttribute("w", WORD_NS, "after", "55");
        xml.writeEndElement();
        xml.writeStartElement("w", "r", WORD_NS);
        if (bold) {
            xml.writeStartElement("w", "rPr", WORD_NS);
            xml.writeEmptyElement("w", "b", WORD_NS);
            xml.writeEndElement();
        }
        xml.writeStartElement("w", "t", WORD_NS);
        xml.writeCharacters(text);
        xml.writeEndElement();
        xml.writeEndElement();
        xml.writeEndElement();
    }

    private static String display(Object value) {
        return Objects.toString(value, "Chưa ghi nhận");
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void entry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}
