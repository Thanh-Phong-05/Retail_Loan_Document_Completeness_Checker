package com.example.retail_loan_document_completeness_checker.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static com.example.retail_loan_document_completeness_checker.services.DocumentScanner.Verdict.*;

class ClamAvDocumentScannerTests {
    @TempDir Path root;

    @Test
    void readinessRequiresACompletePong() throws Exception {
        assertFalse(new ClamAvDocumentScanner(0, 100).respondsToPing());
        for (String response : new String[]{"PONG\0", "PONG", "stream: OK\0"}) {
            try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                var peer = new FutureTask<Void>(() -> {
                    try (var socket = server.accept()) {
                        socket.setSoTimeout(3000);
                        assertArrayEquals("zPING\0".getBytes(StandardCharsets.US_ASCII),
                                socket.getInputStream().readNBytes(6));
                        socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                    }
                    return null;
                });
                var thread = new Thread(peer, "test-clamd-ping");
                thread.setDaemon(true);
                thread.start();
                var scanner = new ClamAvDocumentScanner(server.getLocalPort(), 3000);
                assertEquals("PONG\0".equals(response), scanner.respondsToPing());
                peer.get(4, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void streamsOnlyBytesAndRequiresACompleteCleanRecord() throws Exception {
        assertEquals(CLEAN, exchange("stream: OK\0"));
        assertEquals(REJECTED, exchange("stream: Synthetic-test FOUND\0"));
        assertEquals(UNAVAILABLE, exchange("stream: OK"));
        assertEquals(UNAVAILABLE, exchange("stream: ERROR\0"));
        assertEquals(UNAVAILABLE, exchange("unexpected OK\0"));
        assertEquals(UNAVAILABLE, exchange("x".repeat(1024)));
    }

    @Test
    void missingConfigurationOrSilentEngineCannotReleaseFiles() throws Exception {
        var file = Files.writeString(root.resolve("test.bin"), "synthetic");
        assertEquals(UNAVAILABLE, new ClamAvDocumentScanner(0, 100).scan(file));
        try (var silent = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            assertEquals(UNAVAILABLE, new ClamAvDocumentScanner(silent.getLocalPort(), 150).scan(file));
        }
    }

    private DocumentScanner.Verdict exchange(String reply) throws Exception {
        byte[] sample = "synthetic".repeat(16000).getBytes(StandardCharsets.US_ASCII);
        var staged = Files.write(root.resolve("private.bin"), sample);
        try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(3000);
            var peer = new FutureTask<byte[]>(() -> {
                try (var socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    var in = new DataInputStream(socket.getInputStream());
                    assertArrayEquals("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII), in.readNBytes(10));
                    var bytes = new ByteArrayOutputStream();
                    int n;
                    while ((n = in.readInt()) != 0) {
                        assertTrue(n > 0 && n <= 65536);
                        bytes.write(in.readNBytes(n));
                    }
                    socket.getOutputStream().write(reply.getBytes(StandardCharsets.US_ASCII));
                    return bytes.toByteArray();
                }
            });
            var thread = new Thread(peer, "test-scanner");
            thread.setDaemon(true);
            thread.start();
            var result = new ClamAvDocumentScanner(server.getLocalPort(), 3000).scan(staged);
            assertArrayEquals(sample, peer.get(4, TimeUnit.SECONDS));
            return result;
        }
    }
}
