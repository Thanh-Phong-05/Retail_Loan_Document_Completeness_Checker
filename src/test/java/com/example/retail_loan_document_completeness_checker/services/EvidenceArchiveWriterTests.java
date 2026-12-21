package com.example.retail_loan_document_completeness_checker.services;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.assertj.core.api.Assertions.assertThat;

class EvidenceArchiveWriterTests {
    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+1", "-1", "@SUM(1)", " =1", "\t=1", "\r\n=1", "\uFEFF=1", "＝1", "'=1"})
    void addsVisibleTextBeforeFormulaLikeCells(String text) {
        assertThat(EvidenceArchiveWriter.csvCell(text)).isEqualTo("\"text: " + text + "\"");
    }

    @Test
    void reportTreatsLabelsAsTextAndDoesNotCreateExternalRelationships() throws Exception {
        String label = "Hồ sơ <mẫu> & mã 00123";
        var now = Instant.parse("2026-12-27T00:00:00Z");
        var snapshot = new EvidenceExportSnapshot(
                new EvidenceExportSnapshot.Metadata("DEMO", now, "1.1", EvidenceExportSnapshot.DISCLAIMER),
                new EvidenceExportSnapshot.Scope(label, 1, now, true, "REVIEW_NEEDED", false),
                new EvidenceExportSnapshot.Manifest("DEMO", label, 1, "SYNTHETIC", "HOLD"),
                List.of(), List.of(), List.of(), List.of());
        byte[] bytes = new EvidenceArchiveWriter(JsonMapper.builder().build()).write(snapshot);
        var json = JsonMapper.builder().build().readTree(entry(bytes, "evidence.json"));
        assertThat(json.path("scope").path("applicationId").asString()).isEqualTo(label);
        var docx = entry(bytes, "report.docx");
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var xml = factory.newDocumentBuilder().parse(new ByteArrayInputStream(entry(docx, "word/document.xml")));
        assertThat(xml.getDocumentElement().getTextContent()).contains(label, "HOLD");
        assertThat(new String(entry(docx, "_rels/.rels"), java.nio.charset.StandardCharsets.UTF_8))
                .doesNotContain("TargetMode=\"External\"");
    }

    private static byte[] entry(byte[] zip, String name) throws Exception {
        try (var input = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var item = input.getNextEntry(); item != null; item = input.getNextEntry()) {
                if (item.getName().equals(name)) return input.readAllBytes();
            }
        }
        throw new AssertionError("Missing " + name);
    }

    @Test
    void quotesDelimitersAndEscapesDoubleQuotesWithoutChangingOrdinaryText() {
        assertThat(EvidenceArchiveWriter.csvCell("Tài liệu, \"đã duyệt\"\nTrang 1"))
                .isEqualTo("\"Tài liệu, \"\"đã duyệt\"\"\nTrang 1\"");
        assertThat(EvidenceArchiveWriter.csvCell(20)).isEqualTo("\"20\"");
    }
}
