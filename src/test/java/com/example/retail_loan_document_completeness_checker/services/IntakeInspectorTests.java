package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.TestDocuments;
import com.example.retail_loan_document_completeness_checker.exceptions.FileValidationException;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IntakeInspectorTests {
    @TempDir Path root;

    private FileStorageService storage() {
        return new FileStorageService(root.toString(), DataSize.ofMegabytes(20), path -> DocumentScanner.Verdict.CLEAN);
    }

    private MockMultipartFile pdf(byte[] data) {
        return new MockMultipartFile("files", "demo.pdf", "application/pdf", data);
    }

    @Test
    void countsImagesAndPdfPagesTogetherAndRollsBackAt101() throws Exception {
        var png = new MockMultipartFile("files", "a.PNG", "image/png", TestDocuments.image("png"));
        var jpg = new MockMultipartFile("files", "b.jpeg", "image/jpeg", TestDocuments.image("jpg"));
        var valid = storage().storeAll(List.of(pdf(TestDocuments.pdf(98)), png, jpg));
        assertThat(valid).extracting(StoredFile::pageCount).containsExactly(98, 1, 1);
        assertThatThrownBy(() -> storage().storeAll(List.of(pdf(TestDocuments.pdf(99)), png, jpg)))
                .isInstanceOf(FileValidationException.class).hasMessageContaining("100 pages");
        try (var files = Files.list(root)) {
            assertThat(files.toList()).containsExactlyInAnyOrderElementsOf(valid.stream().map(StoredFile::storagePath).toList());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"OpenAction", "JavaScript", "URI", "EmbeddedFiles"})
    void rejectsInertPolicyMarkersBeforePublishing(String marker) throws Exception {
        try (var document = new PDDocument(); var out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.getDocumentCatalog().getCOSObject().setString(COSName.getPDFName(marker), "inert test label");
            document.save(out);
            assertThatThrownBy(() -> storage().store(pdf(out.toByteArray())))
                    .isInstanceOf(FileValidationException.class).hasMessageContaining("active content");
        }
        try (var files = Files.list(root)) {
            assertThat(files.toList()).isEmpty();
        }
    }

    @Test
    void encryptedFilesRequireResubmission() throws Exception {
        try (var document = new PDDocument(); var out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            var policy = new StandardProtectionPolicy("synthetic-owner", "synthetic-user", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            document.save(out);
            assertThatThrownBy(() -> storage().store(pdf(out.toByteArray())))
                    .isInstanceOf(FileValidationException.class).hasMessageContaining("Encrypted PDF");
        }
    }

    @Test
    void rejectsMismatchedExtensionEvenWithoutDeclaredMime() {
        var mislabeled = new MockMultipartFile("files", "image.pdf", null, TestDocuments.image("png"));
        assertThatThrownBy(() -> storage().store(mislabeled))
                .isInstanceOf(FileValidationException.class).hasMessageContaining("extension");
    }

    @Test
    void refusesXmlAndUnreadablePdf() {
        var xml = new MockMultipartFile("files", "data.xml", "application/xml", "<sample/>".getBytes());
        assertThatThrownBy(() -> storage().store(xml)).isInstanceOf(FileValidationException.class);
        assertThatThrownBy(() -> storage().store(pdf("%PDF-1.4\n".getBytes())))
                .isInstanceOf(FileValidationException.class).hasMessageContaining("structure");
    }
}
