package com.example.retail_loan_document_completeness_checker.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.AsynchronousSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** ClamD INSTREAM on a trusted local port. Never transmit filenames or client-supplied addresses. */
@Component
public final class ClamAvDocumentScanner implements DocumentScanner {
    private final int port;
    private final long timeoutNanos;

    public ClamAvDocumentScanner(@Value("${app.intake.clamd-port:${APP_INTAKE_CLAMD_PORT:0}}") int port,
                                 @Value("${app.intake.scan-timeout-ms:${APP_INTAKE_SCAN_TIMEOUT_MS:5000}}") int timeoutMs) {
        if (port < 0 || port > 65535 || timeoutMs < 1 || timeoutMs > 30000) {
            throw new IllegalArgumentException("Invalid local scanner configuration");
        }
        this.port = port;
        this.timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs);
    }

    @jakarta.annotation.PostConstruct
    void checkStartup() {
        if (!respondsToPing()) {
            org.slf4j.LoggerFactory.getLogger(ClamAvDocumentScanner.class).warn(
                    "ClamD unavailable. Check APP_INTAKE_CLAMD_PORT and the local daemon. Uploads require a clean scan.");
        }
    }

    boolean respondsToPing() {
        if (port == 0) return false;
        long deadline = System.nanoTime() + Math.min(timeoutNanos, TimeUnit.SECONDS.toNanos(2));
        try (var socket = AsynchronousSocketChannel.open()) {
            await(socket.connect(new InetSocketAddress("127.0.0.1", port)), deadline);
            send(socket, ByteBuffer.wrap("zPING\0".getBytes(StandardCharsets.US_ASCII)), deadline);
            return "PONG".equals(readResponse(socket, deadline));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | ExecutionException | TimeoutException | RuntimeException ignored) {
            // No response is a failed readiness check. Each upload still makes a fresh connection.
        }
        return false;
    }

    @Override
    public Verdict scan(Path staged) {
        if (port == 0) return Verdict.UNAVAILABLE;
        long deadline = System.nanoTime() + timeoutNanos;
        try (var socket = AsynchronousSocketChannel.open(); var input = Files.newInputStream(staged)) {
            await(socket.connect(new InetSocketAddress("127.0.0.1", port)), deadline);
            send(socket, ByteBuffer.wrap("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII)), deadline);
            ByteBuffer frame = ByteBuffer.allocate(4 + 65536);
            int count;
            while ((count = input.read(frame.array(), 4, frame.capacity() - 4)) != -1) {
                frame.clear().putInt(count).position(0).limit(4 + count);
                send(socket, frame, deadline);
            }
            send(socket, ByteBuffer.allocate(4), deadline);
            String result = readResponse(socket, deadline);
            if ("stream: OK".equals(result)) return Verdict.CLEAN;
            if (result.startsWith("stream: ") && result.endsWith(" FOUND")) return Verdict.REJECTED;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | ExecutionException | TimeoutException | RuntimeException failure) {
            // Never log file paths or the raw daemon response.
        }
        return Verdict.UNAVAILABLE;
    }

    private static String readResponse(AsynchronousSocketChannel socket, long deadline)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        ByteBuffer reply = ByteBuffer.allocate(1024);
        while (reply.hasRemaining()) {
            int offset = reply.position();
            if (await(socket.read(reply), deadline) < 0) break;
            for (int i = offset; i < reply.position(); i++) {
                if (reply.get(i) != 0) continue;
                if (i != reply.position() - 1) throw new IOException("Unexpected trailing data");
                return new String(reply.array(), 0, i, StandardCharsets.US_ASCII);
            }
        }
        throw new IOException("Incomplete scanner response");
    }

    private static <T> T await(Future<T> task, long deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new TimeoutException();
        return task.get(remaining, TimeUnit.NANOSECONDS);
    }

    private static void send(AsynchronousSocketChannel socket, ByteBuffer bytes, long deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        while (bytes.hasRemaining()) await(socket.write(bytes), deadline);
    }
}
