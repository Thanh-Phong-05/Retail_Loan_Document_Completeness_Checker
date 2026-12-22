package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.exceptions.FileValidationException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.*;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Inspect staged bytes before the file is published, persisted or sent to OCR. */
final class IntakeInspector {
    static final int MAX_PAGES = 100;
    private static final int MAX_OBJECTS = 100_000;
    private static final long MAX_PIXELS = 40_000_000L;
    private static final Set<String> BLOCKED_KEYS = Set.of(
            "AA", "OpenAction", "JS", "JavaScript", "EmbeddedFiles", "EF", "XFA",
            "RichMediaContent", "URI", "AF", "Collection");
    private static final Set<String> BLOCKED_ACTIONS = Set.of(
            "JavaScript", "Launch", "GoToR", "GoToE", "URI", "SubmitForm", "ImportData",
            "Movie", "Sound", "Rendition", "GoTo3DView");

    private IntakeInspector() {}

    static int inspect(Path staged, String mime) {
        try {
            if (!"application/pdf".equals(mime)) {
                inspectImage(staged);
                return 1;
            }
            try (var pdf = Loader.loadPDF(staged.toFile())) {
                if (pdf.isEncrypted()) throw locked();
                checkGraph(pdf.getDocument().getTrailer());
                int pages = 0;
                for (var ignored : pdf.getPages()) {
                    if (++pages > MAX_PAGES) throw tooManyPages();
                }
                if (pages == 0 || pages != pdf.getNumberOfPages()) throw unreadable();
                return pages;
            }
        } catch (InvalidPasswordException ex) {
            throw locked();
        } catch (FileValidationException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw unreadable();
        }
    }

    private static void inspectImage(Path staged) throws IOException {
        try (var stream = new FileImageInputStream(staged.toFile())) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw unreadable();
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) {
                    throw new FileValidationException("IMAGE_TOO_LARGE", "Image exceeds the pixel limit");
                }
                // Decode a subsampled image to check the data without allocating a full-size raster.
                var options = reader.getDefaultReadParam();
                options.setSourceSubsampling(4, 4, 0, 0);
                if (reader.read(0, options) == null) throw unreadable();
            } finally {
                reader.dispose();
            }
        }
    }

    private static void checkGraph(COSBase root) {
        var queue = new ArrayDeque<COSBase>();
        var seen = Collections.newSetFromMap(new IdentityHashMap<COSBase, Boolean>());
        queue.add(root);
        while (!queue.isEmpty()) {
            COSBase item = queue.removeFirst();
            if (!seen.add(item)) continue;
            if (seen.size() + queue.size() > MAX_OBJECTS) throw unreadable();
            if (item instanceof COSObject ref) {
                COSBase value = ref.getObject();
                if (value != null) queue.add(value);
            } else if (item instanceof COSArray list) {
                if (list.size() > MAX_OBJECTS) throw unreadable();
                for (COSBase child : list) queue.add(child);
            } else if (item instanceof COSDictionary dict) {
                String action = dict.getNameAsString(COSName.S, "");
                if (BLOCKED_ACTIONS.contains(action) || "Filespec".equals(dict.getNameAsString(COSName.TYPE))
                        || (dict instanceof COSStream && dict.containsKey(COSName.F))) {
                    throw unsafe();
                }
                for (var entry : dict.entrySet()) {
                    if (BLOCKED_KEYS.contains(entry.getKey().getName())) throw unsafe();
                    queue.add(entry.getValue());
                }
            }
        }
    }

    static FileValidationException tooManyPages() {
        return new FileValidationException("PAGE_LIMIT", "A dossier may contain at most 100 pages");
    }

    private static FileValidationException unsafe() {
        return new FileValidationException("UNSAFE_PDF", "PDF contains active content, attachments or external references");
    }

    private static FileValidationException locked() {
        return new FileValidationException("ENCRYPTED", "Encrypted PDF. Resubmit an unlocked copy through the lender channel");
    }

    private static FileValidationException unreadable() {
        return new FileValidationException("DOCUMENT_READ_ERROR", "Cannot verify the document structure. Resubmit a readable document");
    }
}
