package com.example.retail_loan_document_completeness_checker;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class TestDocuments {
    private TestDocuments() {}

    public static byte[] pdf(int pages) {
        return pdf(pages, 0, 1);
    }

    public static byte[] pdf(int pages, int size, int variant) {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) doc.addPage(new PDPage());
            doc.getDocumentInformation().setTitle("Synthetic " + variant);
            doc.save(out);
            byte[] data = out.toByteArray();
            if (size <= data.length) return data;
            // Pad before startxref, preserving object offsets and the final EOF marker.
            int pos = new String(data, StandardCharsets.ISO_8859_1).lastIndexOf("startxref");
            int end = size - (data.length - pos);
            byte[] padded = Arrays.copyOf(data, size);
            Arrays.fill(padded, pos, end, (byte) ' ');
            System.arraycopy(data, pos, padded, end, data.length - pos);
            return padded;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static byte[] image(String format) {
        try (var out = new ByteArrayOutputStream()) {
            ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), format, out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
