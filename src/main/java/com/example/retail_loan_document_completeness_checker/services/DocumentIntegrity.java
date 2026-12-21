package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.exceptions.FileStorageException;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Bind each read to the exact bytes admitted at intake. */
public final class DocumentIntegrity {
    private static final int LIMIT = 20 * 1024 * 1024;

    private DocumentIntegrity() {}

    public static void verify(Path path, String expected) {
        read(path, expected, false);
    }

    static Resource preview(Path path, String expected) {
        return new ByteArrayResource(read(path, expected, true));
    }

    private static byte[] read(Path path, String expected, boolean capture) {
        if (expected == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileStorageException("Document unavailable", null);
        }
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var hash = MessageDigest.getInstance("SHA-256");
            long size = Files.size(path);
            if (size < 1 || size > LIMIT) throw new FileStorageException("Invalid document size", null);
            byte[] bytes = capture ? new byte[(int) size] : new byte[65536];
            int total = 0;
            while (total < size) {
                int offset = capture ? total : 0;
                int count = stream.read(bytes, offset, Math.min(bytes.length, (int) size - total));
                if (count < 0) break;
                hash.update(bytes, offset, count);
                total += count;
            }
            if (total != size || stream.read() != -1
                    || !expected.equalsIgnoreCase(HexFormat.of().formatHex(hash.digest()))) {
                throw new FileStorageException("Stored document integrity check failed", null);
            }
            return bytes;
        } catch (IOException | NoSuchAlgorithmException ex) {
            throw new FileStorageException("Document verification unavailable", ex);
        }
    }
}
