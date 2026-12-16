package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.exceptions.FileValidationException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileStorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileStorageServiceTests {

    @TempDir
    Path temporaryDirectory;

    private FileStorageService storage() {
        return new FileStorageService(temporaryDirectory.toString(), DataSize.ofMegabytes(20));
    }

    @Test
    void acceptsTheExactLimitAndKeepsTheOriginalBytes() throws Exception {
        byte[] bytes = pdfBytes(20 * 1024 * 1024);
        StoredFile stored = storage().store(new MockMultipartFile("files", "limit.pdf", "application/pdf", bytes));

        assertThat(Files.size(stored.storagePath())).isEqualTo(bytes.length);
        assertThat(stored.sha256()).isEqualTo(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes)));
    }

    @Test
    void rejectsOneByteOverTheLimitAndCleansUpTheBatch() throws Exception {
        var valid = new MockMultipartFile("files", "valid.pdf", "application/pdf", pdfBytes(32));
        var oversized = new MockMultipartFile("files", "over.pdf", "application/pdf", pdfBytes(20 * 1024 * 1024 + 1));

        assertThatThrownBy(() -> storage().storeAll(List.of(valid, oversized)))
                .isInstanceOf(MaxUploadSizeExceededException.class);
        try (var storedPaths = Files.list(temporaryDirectory)) {
            assertThat(storedPaths).isEmpty();
        }
    }

    private static byte[] pdfBytes(int length) {
        byte[] bytes = new byte[length];
        byte[] header = "%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, bytes, 0, header.length);
        return bytes;
    }

    @Test
    void rejectsStoredPathOutsideStorageRoot() {
        var storage = storage();
        assertThatThrownBy(() -> storage.loadAsResource("../other.pdf"))
                .isInstanceOf(FileValidationException.class);
    }

    @Test
    void missingStoredFileDoesNotExposeAResource() {
        var storage = storage();
        assertThatThrownBy(() -> storage.loadAsResource("missing.pdf"))
                .isInstanceOf(FileStorageException.class);
    }

    @Test
    void storesDocumentWithGeneratedNameAndSha256() throws Exception {
        byte[] content = "%PDF-1.4\nexample".getBytes(StandardCharsets.US_ASCII);
        var file = new MockMultipartFile("files", "statement.pdf", "application/pdf", content);
        var storage = storage();

        StoredFile stored = storage.store(file);

        assertThat(stored.originalFileName()).isEqualTo("statement.pdf");
        assertThat(stored.storedFileName()).endsWith(".pdf").doesNotContain("statement");
        assertThat(stored.sha256()).isEqualTo(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(content)));
        assertThat(Files.readAllBytes(stored.storagePath())).isEqualTo(content);
    }

    @Test
    void rejectsFileWhoseContentDoesNotMatchDeclaredType() {
        var file = new MockMultipartFile(
                "files",
                "fake.pdf",
                "application/pdf",
                "not a pdf".getBytes(StandardCharsets.UTF_8)
        );
        var storage = storage();

        assertThatThrownBy(() -> storage.store(file))
                .isInstanceOf(FileValidationException.class)
                .hasMessageContaining("PDF, PNG và JPEG");
    }

    @Test
    void removesAlreadyStoredFilesWhenAFollowingFileIsInvalid() throws Exception {
        var valid = new MockMultipartFile(
                "files",
                "valid.pdf",
                "application/pdf",
                "%PDF-1.4\nexample".getBytes(StandardCharsets.US_ASCII)
        );
        var invalid = new MockMultipartFile(
                "files",
                "invalid.pdf",
                "application/pdf",
                "not a pdf".getBytes(StandardCharsets.UTF_8)
        );
        var storage = storage();

        assertThatThrownBy(() -> storage.storeAll(List.of(valid, invalid)))
                .isInstanceOf(FileValidationException.class);
        try (var storedPaths = Files.list(temporaryDirectory)) {
            assertThat(storedPaths).isEmpty();
        }
    }
}
