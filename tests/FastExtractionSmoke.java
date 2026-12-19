package cn.directunzip.mobile;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class FastExtractionSmoke {
    private static void run(Path zip, Path output, boolean fail, boolean cancel) throws Exception {
        AtomicInteger open = new AtomicInteger();
        ArchiveEngine.OutputTree tree = new ArchiveEngine.OutputTree() {
            public boolean direct() { return true; }
            public void directory(String name) throws IOException { Files.createDirectories(output.resolve(name)); }
            public OutputStream file(String name) throws IOException {
                Path path = output.resolve(name);
                Files.createDirectories(path.getParent());
                OutputStream sink = fail || cancel ? OutputStream.nullOutputStream() : Files.newOutputStream(path);
                open.incrementAndGet();
                return new FilterOutputStream(sink) {
                    public void write(byte[] data, int start, int count) throws IOException {
                        if (fail) throw new IOException("injected failure");
                        out.write(data, start, count);
                    }
                    public void close() throws IOException {
                        try { super.close(); } finally { open.decrementAndGet(); }
                    }
                };
            }
        };
        class Meter implements ArchiveEngine.Cancellation, ArchiveEngine.Progress {
            volatile long bytes;
            int percent = -1;
            public void check() throws IOException {
                if (cancel && bytes > 0) throw new InterruptedIOException("cancel test");
            }
            public void bytes(long done, long total) {
                if (done < bytes || done > total) throw new AssertionError("Invalid byte count");
                bytes = done;
            }
            public void update(int next) {
                if (next <= percent || next > 99) throw new AssertionError("Invalid progress");
                percent = next;
            }
        }
        Meter meter = new Meter();
        try (FileChannel input = FileChannel.open(zip)) {
            ArchiveEngine.Package archive = ArchiveEngine.inspect(input, meter);
            long start = System.nanoTime();
            try {
                ArchiveEngine.extract(input, archive, null, tree, meter, meter);
                if (fail || cancel || meter.bytes != archive.total || meter.percent != 99)
                    throw new AssertionError("Unexpected completion");
                System.out.printf("Android JVM %s: %.1f MiB/s%n", zip.getFileName(),
                        archive.total * 1e9 / (System.nanoTime() - start) / 1048576);
            } catch (IOException ex) {
                if (cancel && ex instanceof InterruptedIOException && "cancel test".equals(ex.getMessage())) return;
                if (fail && "injected failure".equals(ex.getMessage())) return;
                throw ex;
            } finally {
                if (open.get() != 0) throw new AssertionError("Output still open");
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path zip = Paths.get(args[0]), output = Paths.get(args[1]);
        run(zip, output, false, false);
        run(zip, output, true, false);
        run(zip, output, false, true);
    }
}
