package com.example.retail_loan_document_completeness_checker.services;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EvidenceArchiveWriterTests {
    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+1", "-1", "@SUM(1)", " =1", "\t=1", "\r\n=1", "\uFEFF=1", "＝1", "'=1"})
    void addsVisibleTextBeforeFormulaLikeCells(String text) {
        assertThat(EvidenceArchiveWriter.csvCell(text)).isEqualTo("\"text: " + text + "\"");
    }

    @Test
    void quotesDelimitersAndEscapesDoubleQuotesWithoutChangingOrdinaryText() {
        assertThat(EvidenceArchiveWriter.csvCell("Tài liệu, \"đã duyệt\"\nTrang 1"))
                .isEqualTo("\"Tài liệu, \"\"đã duyệt\"\"\nTrang 1\"");
        assertThat(EvidenceArchiveWriter.csvCell(20)).isEqualTo("\"20\"");
    }
}
