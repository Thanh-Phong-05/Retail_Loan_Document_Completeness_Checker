package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.models.IntakeInventory;
import com.example.retail_loan_document_completeness_checker.exceptions.FileStorageException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileValidationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class FileStorageService {

    static final int MAX_FILES = 20;
    private final Path storageRoot;
    private final long maxFileSize;
    private final DocumentScanner scanner;
    private static final long BATCH_BUDGET_NANOS = java.time.Duration.ofSeconds(105).toNanos();

    // Stop between files, including after the last scan. Never commit a timed-out partial receipt.
    private static void checkBudget(long started) {
        if (System.nanoTime() - started >= BATCH_BUDGET_NANOS) {
            throw new FileValidationException("BATCH_TIMEOUT", "Batch processing timed out. Batch not saved.");
        }
    }

    public FileStorageService(@Value("${app.storage.location:uploads}") String storageLocation,
                              @Value("${spring.servlet.multipart.max-file-size:20MB}") DataSize maxFileSize,
                              DocumentScanner scanner) {
        this.scanner = scanner;
        storageRoot = Path.of(storageLocation).toAbsolutePath().normalize();
        long limit = DataSize.ofMegabytes(20).toBytes();
        this.maxFileSize = maxFileSize.isNegative() ? limit : Math.min(limit, maxFileSize.toBytes());
    }

    public List<StoredFile> storeAll(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            throw new FileValidationException("At least one document is required");
        }
        if (files.size() > MAX_FILES) {
            throw new FileValidationException("A dossier may contain at most " + MAX_FILES + " files");
        }

        long started = System.nanoTime();
        List<StoredFile> storedFiles = new ArrayList<>();
        try {
            int pages = 0;
            for (MultipartFile file : files) {
                int position = storedFiles.size() + 1;
                try {
                    StoredFile saved = store(file);
                    storedFiles.add(saved);
                    checkBudget(started);
                    pages += saved.pageCount();
                    if (pages > IntakeInspector.MAX_PAGES) throw IntakeInspector.tooManyPages();
                } catch (FileValidationException invalid) {
                    // Keep the existing atomic batch contract. Never echo filenames or raw parser errors.
                    throw new FileValidationException(invalid.reasonCode(), "File " + position + " of " + files.size()
                            + " rejected. Batch not saved. " + invalid.getMessage());
                }
            }
            return List.copyOf(storedFiles);
        } catch (RuntimeException exception) {
            deleteAll(storedFiles);
            throw exception;
        }
    }

    record Batch(List<StoredFile> files, IntakeInventory inventory) {}

    /** Opt-in only. The legacy upload and manifest import keep their atomic contract. */
    Batch receive(List<MultipartFile> files, UploadDossierRequest.Declaration declaration) {
        if (declaration == null) return new Batch(storeAll(files), null);
        int total = declaration.declaredCount();
        if (files == null || files.isEmpty() || total < 1 || total > MAX_FILES
                || declaration.blocked() == null || files.size() + declaration.blocked().size() != total) {
            throw new FileValidationException("Declared count does not match the submitted batch");
        }
        String[] reasons = new String[total];
        for (var blocked : declaration.blocked()) {
            int i = blocked.position() - 1;
            if (i < 0 || i >= total || reasons[i] != null || blocked.reasonCode() == null) {
                throw new FileValidationException("Invalid or duplicate blocked position");
            }
            reasons[i] = blocked.reasonCode();
        }

        long started = System.nanoTime();
        List<StoredFile> saved = new ArrayList<>();
        List<IntakeInventory.Item> items = new ArrayList<>();
        var uploads = files.iterator();
        int pages = 0;
        boolean unavailable = false;
        try {
            for (int i = 0; i < total; i++) {
                checkBudget(started);
                String clientId = String.format(Locale.ROOT, "U%02d", i + 1);
                if (reasons[i] != null) {
                    items.add(new IntakeInventory.Item(clientId, "BLOCKED", reasons[i], "CLIENT", null));
                    continue;
                }
                StoredFile file;
                try {
                    MultipartFile upload = uploads.next();
                    if (unavailable) throw scannerUnavailable();
                    file = store(upload);
                } catch (FileValidationException invalid) {
                    if ("PAGE_LIMIT".equals(invalid.reasonCode())) throw invalid;
                    String reason = invalid.reasonCode();
                    unavailable = "SCAN_UNAVAILABLE".equals(reason);
                    String state = unavailable || "SCAN_REJECTED".equals(reason) || "UNSAFE_PDF".equals(reason)
                            ? "QUARANTINED" : "BLOCKED";
                    items.add(new IntakeInventory.Item(clientId, state, reason, "SERVER", null));
                    continue;
                }
                saved.add(file);
                pages += file.pageCount();
                if (pages > IntakeInspector.MAX_PAGES) throw IntakeInspector.tooManyPages();
                items.add(new IntakeInventory.Item(clientId, "RECEIVED", null, "SERVER", file.fileId()));
            }
            checkBudget(started);
            if (saved.isEmpty()) {
                String reason = unavailable ? "SCAN_UNAVAILABLE" : items.stream()
                        .filter(item -> "QUARANTINED".equals(item.state()))
                        .map(IntakeInventory.Item::reasonCode).findFirst().orElse("INVALID_DOCUMENT");
                throw new FileValidationException(reason, "No files accepted. Batch not saved.", items);
            }
            return new Batch(List.copyOf(saved),
                    new IntakeInventory(UUID.randomUUID().toString(), total, saved.size(), items));
        } catch (RuntimeException ex) {
            deleteAll(saved);
            throw ex;
        }
    }

    Resource loadAsResource(String storedFileName, String expectedHash) {
        Path filePath = storageRoot.resolve(storedFileName).normalize();
        if (!storageRoot.equals(filePath.getParent()) || storedFileName.endsWith(".tmp")) {
            throw new FileValidationException("Invalid document file path");
        }
        return DocumentIntegrity.preview(filePath, expectedHash);
    }

    StoredFile store(MultipartFile file) {
        validateBasicMetadata(file);

        String fileId = UUID.randomUUID().toString();
        Path temporaryFile = null;
        try {
            Files.createDirectories(storageRoot);
            temporaryFile = Files.createTempFile(storageRoot, "upload-", ".tmp");

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String detectedContentType;
            try (InputStream raw = new BufferedInputStream(file.getInputStream())) {
                raw.mark(8);
                byte[] header = raw.readNBytes(8);
                raw.reset();
                detectedContentType = detectContentType(header);
                validateDeclaredContentType(file.getContentType(), detectedContentType);

                try (DigestInputStream input = new DigestInputStream(raw, digest)) {
                    try (var output = Files.newOutputStream(temporaryFile)) {
                        byte[] buffer = new byte[8192];
                        long count = 0;
                        for (int n; (n = input.read(buffer)) != -1;) {
                            count += n;
                            if (count > maxFileSize) throw new MaxUploadSizeExceededException(maxFileSize);
                            output.write(buffer, 0, n);
                        }
                        if (count != file.getSize()) throw new FileValidationException("Document size mismatch");
                    }
                }
            }

            String originalName = normalizedOriginalName(file.getOriginalFilename());
            String lowerName = originalName.toLowerCase(Locale.ROOT);
            String extension = extensionFor(detectedContentType);
            if (!lowerName.endsWith(extension) && !(".jpg".equals(extension) && lowerName.endsWith(".jpeg"))) {
                throw new FileValidationException("Document extension does not match its content");
            }
            DocumentScanner.Verdict verdict = scanner.scan(temporaryFile);
            if (verdict == DocumentScanner.Verdict.REJECTED) {
                throw new FileValidationException("SCAN_REJECTED", "Document blocked by security scan");
            }
            if (verdict != DocumentScanner.Verdict.CLEAN) throw scannerUnavailable();
            String hash = HexFormat.of().formatHex(digest.digest());
            DocumentIntegrity.verify(temporaryFile, hash);
            int pageCount = IntakeInspector.inspect(temporaryFile, detectedContentType);
            String storedFileName = fileId + extension;
            Path destination = storageRoot.resolve(storedFileName).normalize();
            if (!destination.startsWith(storageRoot)) {
                throw new FileValidationException("Invalid destination path");
            }
            try {
                Files.move(temporaryFile, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicMoveFailure) {
                Files.move(temporaryFile, destination);
            }
            temporaryFile = null;

            return new StoredFile(
                    fileId,
                    originalName,
                    storedFileName,
                    destination,
                    detectedContentType,
                    file.getSize(),
                    hash, pageCount
            );
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new FileStorageException("Could not store uploaded document", exception);
        } finally {
            deleteQuietly(temporaryFile);
        }
    }

    public void deleteAll(List<StoredFile> files) {
        files.forEach(file -> deleteQuietly(file.storagePath()));
    }

    private static FileValidationException scannerUnavailable() {
        return new FileValidationException("SCAN_UNAVAILABLE", "Scan incomplete. Retry later.");
    }

    private void validateBasicMetadata(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new FileValidationException("Uploaded documents must not be empty");
        }
        if (maxFileSize >= 0 && file.getSize() > maxFileSize) {
            throw new MaxUploadSizeExceededException(maxFileSize);
        }
        normalizedOriginalName(file.getOriginalFilename());
    }

    private String normalizedOriginalName(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new FileValidationException("Each document must have a file name");
        }
        String normalized = originalFilename.replace('\\', '/');
        String fileName = normalized.substring(normalized.lastIndexOf('/') + 1);
        if (fileName.isBlank() || fileName.equals(".") || fileName.equals("..")
                || fileName.length() > 255 || normalized.contains("../")) {
            throw new FileValidationException("Invalid document file name");
        }
        return fileName;
    }

    private String detectContentType(byte[] header) {
        if (startsWith(header, new byte[]{'%', 'P', 'D', 'F', '-'})) {
            return "application/pdf";
        }
        if (startsWith(header, new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})) {
            return "image/png";
        }
        if (startsWith(header, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
            return "image/jpeg";
        }
        throw new FileValidationException("Tệp không đúng định dạng hoặc nội dung không hợp lệ. Chỉ hỗ trợ tài liệu PDF, PNG và JPEG.");
    }

    private boolean startsWith(byte[] value, byte[] prefix) {
        if (value.length < prefix.length) {
            return false;
        }
        for (int index = 0; index < prefix.length; index++) {
            if (value[index] != prefix[index]) {
                return false;
            }
        }
        return true;
    }

    private void validateDeclaredContentType(String declaredContentType, String detectedContentType) {
        if (declaredContentType == null || declaredContentType.isBlank()) {
            return;
        }
        String normalized = declaredContentType.toLowerCase(Locale.ROOT);
        if ("image/jpg".equals(normalized)) {
            normalized = "image/jpeg";
        }
        if (!detectedContentType.equals(normalized)) {
            throw new FileValidationException("Document content does not match its declared content type");
        }
    }

    private String extensionFor(String contentType) {
        return switch (contentType) {
            case "application/pdf" -> ".pdf";
            case "image/png" -> ".png";
            case "image/jpeg" -> ".jpg";
            default -> throw new FileValidationException("Unsupported document type");
        };
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }
}
