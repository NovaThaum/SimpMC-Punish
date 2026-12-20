package me.simpmc.simpmcpunish.util;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Append-only audit trail for administrative actions.
 *
 * <p>Each line uses the format
 * {@code <ISO-8601 timestamp> | <actor> | <action> | <target> | <detail>}.
 * Newlines and pipe characters inside a field are escaped, so every record
 * stays on exactly one line and the tail reader can split on {@code \n}.</p>
 *
 * <p>Writes are asynchronous: callers only format the line and offer it to a
 * bounded queue, which a single daemon writer thread drains. When the queue is
 * full the event is dropped (and counted) instead of blocking the caller; one
 * rate-limited warning per 30 seconds explains the drops. The file is rotated
 * once it would exceed 10 MB, keeping a single {@code audit.log.1}.</p>
 */
public final class AuditLog implements AuditSink {
    /** Default rotation threshold (10 MB). */
    public static final long DEFAULT_MAX_BYTES = 10L * 1024L * 1024L;
    /** Default number of queued records before new ones are dropped. */
    public static final int DEFAULT_QUEUE_CAPACITY = 4096;

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneOffset.UTC);
    private static final String MISSING_VALUE = "-";

    private final Path file;
    private final Path rotatedFile;
    private final Logger logger;
    private final RateLimitedLogger rateLimitedLog;
    private final BlockingQueue<String> queue;
    private final ExecutorService executor;
    private final long maxBytes;
    private final AtomicLong dropped = new AtomicLong();
    private volatile boolean running = true;

    // The following two fields are only touched by the writer thread.
    private BufferedWriter writer;
    private long writtenBytes;

    public AuditLog(Path file, Logger logger) {
        this(file, logger, DEFAULT_MAX_BYTES, DEFAULT_QUEUE_CAPACITY);
    }

    /** Testable constructor with an explicit rotation limit and queue capacity. */
    AuditLog(Path file, Logger logger, long maxBytes, int queueCapacity) {
        this.file = file.toAbsolutePath();
        this.rotatedFile = this.file.resolveSibling(this.file.getFileName() + ".1");
        this.logger = logger;
        this.rateLimitedLog = new RateLimitedLogger(logger, 30_000L);
        this.maxBytes = Math.max(1024L, maxBytes);
        this.queue = new ArrayBlockingQueue<>(Math.max(1, queueCapacity));
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "SimpMC-Punish-Audit");
            thread.setDaemon(true);
            return thread;
        });
        this.executor.execute(this::runLoop);
    }

    // ------------------------------------------------------------------
    // Recording
    // ------------------------------------------------------------------

    @Override
    public void record(String actor, String action, String target, String detail) {
        if (!this.running) {
            return;
        }
        try {
            String line = formatLine(Instant.now(), actor, action, target, detail);
            if (!this.queue.offer(line)) {
                this.dropped.incrementAndGet();
                this.rateLimitedLog.warning("audit-queue-full",
                        "审计日志队列已满，正在丢弃审计记录（不影响处罚功能）", null);
            }
        } catch (RuntimeException exception) {
            // Auditing must never break the caller.
            this.rateLimitedLog.warning("audit-record", "生成审计日志失败", exception);
        }
    }

    /** Number of records dropped because the queue was full (diagnostics/tests). */
    public long droppedCount() {
        return this.dropped.get();
    }

    /** The current audit file (for diagnostics and the {@code /simpunish audit} footer). */
    public Path file() {
        return this.file;
    }

    // ------------------------------------------------------------------
    // File tail (read side)
    // ------------------------------------------------------------------

    /**
     * Reads the last {@code maxLines} records, falling back to the rotated file
     * when the live file is missing or empty.
     */
    public List<String> tail(int maxLines) throws IOException {
        List<String> lines = readTail(this.file, maxLines);
        if (lines.isEmpty()) {
            lines = readTail(this.rotatedFile, maxLines);
        }
        return lines;
    }

    /**
     * Reads the last {@code maxLines} lines of {@code file} efficiently by
     * seeking backwards from the end instead of scanning the whole file.
     */
    public static List<String> readTail(Path file, int maxLines) throws IOException {
        if (maxLines <= 0 || file == null || !Files.isRegularFile(file)) {
            return List.of();
        }
        try (RandomAccessFile handle = new RandomAccessFile(file.toFile(), "r")) {
            long length = handle.length();
            if (length <= 0L) {
                return List.of();
            }
            // Search for the start of the requested line window. A trailing newline
            // terminates the last line and must not count as an extra line break.
            long effectiveLength = length;
            handle.seek(length - 1L);
            if (handle.read() == '\n') {
                effectiveLength--;
            }
            if (effectiveLength <= 0L) {
                return List.of();
            }
            long position = effectiveLength;
            int newlines = 0;
            long lineStart = 0L;
            boolean foundStart = false;
            byte[] buffer = new byte[8192];
            while (position > 0L) {
                int chunk = (int) Math.min(buffer.length, position);
                position -= chunk;
                handle.seek(position);
                handle.readFully(buffer, 0, chunk);
                for (int index = chunk - 1; index >= 0; --index) {
                    if (buffer[index] == '\n') {
                        newlines++;
                        if (newlines >= maxLines) {
                            lineStart = position + index + 1L;
                            foundStart = true;
                            break;
                        }
                    }
                }
                if (foundStart) {
                    break;
                }
            }
            long remaining = length - lineStart;
            if (remaining <= 0L) {
                return List.of();
            }
            byte[] content = new byte[(int) remaining];
            handle.seek(lineStart);
            handle.readFully(content);
            String text = new String(content, StandardCharsets.UTF_8);
            List<String> lines = new ArrayList<>();
            for (String line : text.split("\n", -1)) {
                String cleaned = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
                if (!cleaned.isEmpty()) {
                    lines.add(cleaned);
                }
            }
            if (lines.size() > maxLines) {
                return List.copyOf(lines.subList(lines.size() - maxLines, lines.size()));
            }
            return List.copyOf(lines);
        }
    }

    // ------------------------------------------------------------------
    // Formatting helpers (pure, unit tested)
    // ------------------------------------------------------------------

    /** Builds one audit line without a trailing newline. */
    public static String formatLine(Instant timestamp, String actor, String action, String target,
                                    String detail) {
        Instant safeTimestamp = timestamp == null ? Instant.now() : timestamp;
        return TIMESTAMP.format(safeTimestamp) + " | " + escape(actor) + " | " + escape(action) + " | "
                + escape(target) + " | " + escape(detail);
    }

    /**
     * Escapes a field so it can never break the line format.
     *
     * <p>Backslashes are escaped first, then {@code |} becomes {@code \|} and
     * both CR and LF become {@code \n}. Blank values are rendered as
     * {@value #MISSING_VALUE}.</p>
     */
    public static String escape(String value) {
        if (value == null || value.isEmpty()) {
            return MISSING_VALUE;
        }
        StringBuilder escaped = new StringBuilder(value.length() + 8);
        for (int index = 0; index < value.length(); ++index) {
            char current = value.charAt(index);
            switch (current) {
                case '\\' -> escaped.append("\\\\");
                case '|' -> escaped.append("\\|");
                case '\n', '\r' -> escaped.append("\\n");
                default -> escaped.append(current);
            }
        }
        return escaped.toString();
    }

    /**
     * Whether a file of {@code sizeBytes} bytes must be rotated before another
     * record is appended.
     */
    public static boolean needsRotation(long sizeBytes, long maxBytes) {
        return maxBytes > 0L && sizeBytes >= maxBytes;
    }

    // ------------------------------------------------------------------
    // Writer thread
    // ------------------------------------------------------------------

    private void runLoop() {
        try {
            while (true) {
                String line = this.queue.poll(100L, TimeUnit.MILLISECONDS);
                if (line == null) {
                    if (!this.running) {
                        break;
                    }
                    continue;
                }
                this.writeLine(line);
            }
            String remaining;
            while ((remaining = this.queue.poll()) != null) {
                this.writeLine(remaining);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException exception) {
            this.logger.log(Level.WARNING, "审计日志写入线程异常退出（不影响处罚功能）", exception);
        } finally {
            this.closeWriter();
        }
    }

    private void writeLine(String line) {
        try {
            int bytes = line.getBytes(StandardCharsets.UTF_8).length + 1;
            if (this.writer == null) {
                this.openWriter();
            }
            if (needsRotation(this.writtenBytes + bytes, this.maxBytes)) {
                this.rotate();
            }
            this.writer.write(line);
            this.writer.write('\n');
            this.writer.flush();
            this.writtenBytes += bytes;
        } catch (IOException exception) {
            this.closeWriter();
            this.rateLimitedLog.warning("audit-write", "写入审计日志失败（不影响处罚功能）", exception);
        }
    }

    private void openWriter() throws IOException {
        Path parent = this.file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        this.writtenBytes = Files.exists(this.file) ? Files.size(this.file) : 0L;
        this.writer = Files.newBufferedWriter(this.file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private void rotate() throws IOException {
        this.closeWriter();
        Files.deleteIfExists(this.rotatedFile);
        if (Files.exists(this.file)) {
            Files.move(this.file, this.rotatedFile, StandardCopyOption.REPLACE_EXISTING);
        }
        this.writtenBytes = 0L;
        this.openWriter();
    }

    private void closeWriter() {
        BufferedWriter current = this.writer;
        this.writer = null;
        if (current == null) {
            return;
        }
        try {
            current.close();
        } catch (IOException exception) {
            this.logger.log(Level.FINE, "关闭审计日志文件失败", exception);
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    /** Drains the queue and closes the writer; safe to call more than once. */
    public void shutdown() {
        if (!this.running) {
            return;
        }
        this.running = false;
        this.executor.shutdown();
        try {
            if (!this.executor.awaitTermination(3L, TimeUnit.SECONDS)) {
                this.executor.shutdownNow();
                this.executor.awaitTermination(1L, TimeUnit.SECONDS);
            }
        } catch (InterruptedException interrupted) {
            this.executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}