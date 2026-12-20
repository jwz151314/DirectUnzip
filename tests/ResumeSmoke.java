package cn.directunzip.mobile;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.util.Arrays;

public final class ResumeSmoke {
    static final String CODE = "fixture-only";
    static final long MIB = ResumeOutput.MIB;

    static class Interrupt implements ArchiveEngine.Cancellation {
        boolean stopped;
        long resumed, writePosition = -1, writeTotal;
        boolean sawPartialWrite;
        public void writing(long done, long total) {
            require(total > 0 && done >= 0 && done <= total);
            if (done == 0) {
                writeTotal = total;
                sawPartialWrite = false;
            } else {
                require(total == writeTotal && done > writePosition);
                if (done < total) sawPartialWrite = true;
            }
            writePosition = done;
        }
        public void check() throws IOException {
            if (stopped) throw new InterruptedIOException();
        }
        public void bytes(long done, long total) { if (done > 2 * MIB) stopped = true; }
        public void resuming(long size) { resumed = size; }
    }

    static void require(boolean ok) { if (!ok) throw new AssertionError(); }

    static void write(File root, FileChannel input, FileChannel cover, File video, Interrupt job) throws Exception {
        try (ResumeOutput out = new ResumeOutput(new FileOutputStream(video), root, "video",
                (size, extra) -> {
                    require(size + (size / (512 * 1024) + 1) * 28 >= extra && extra > MIB);
                    VideoSpace.check(VideoSpace.UNKNOWN, 128 * MIB, false, size, extra);
                }, job)) {
            VideoEngine.create(input, cover, "sample.bin", CODE, out, pct -> {}, job);
            require(out.reused() == job.resumed);
        }
    }

    static byte[] extract(File root, File video, Interrupt job) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (FileChannel file = FileChannel.open(video.toPath())) {
            ArchiveEngine.Package archive = ArchiveEngine.inspect(file, job);
            ArchiveEngine.extract(file, archive, CODE, new ArchiveEngine.OutputTree() {
                public void directory(String path) { throw new AssertionError(); }
                public OutputStream file(String path) throws IOException {
                    ResumeOutput out = new ResumeOutput(bytes, root, path, (size, extra) -> {}, job);
                    out.prepare(archive.total);
                    return out;
                }
            }, pct -> {}, job);
        }
        return bytes.toByteArray();
    }

    static void expectShortage(long target, long cache, boolean shared, long size, long extra) throws Exception {
        try {
            VideoSpace.check(target, cache, shared, size, extra);
            throw new AssertionError("Expected insufficient space");
        } catch (IOException expected) {
            require(expected.getMessage().contains("空间"));
        }
    }

    static void checkVideoSpace() throws Exception {
        long unknown = VideoSpace.UNKNOWN;
        require(VideoSpace.availableBytes(0, 0, 4096, 4096) == unknown);
        require(VideoSpace.availableBytes(100, -1, 4096, 4096) == unknown);
        require(VideoSpace.availableBytes(100, 0, 4096, 4096) == 0);
        require(VideoSpace.availableBytes(100, 4, 1024, 4096) == 4096);
        require(VideoSpace.availableBytes(100, 4, 0, 4096) == 16384);
        require(VideoSpace.availableBytes(Long.MAX_VALUE, Long.MAX_VALUE, 4096, 0) == Long.MAX_VALUE);
        VideoSpace.check(unknown, 0, false, MIB, 0);
        VideoSpace.check(unknown, 65 * MIB, false, MIB, MIB);
        expectShortage(unknown, 65 * MIB - 1, false, MIB, MIB);
        expectShortage(0, 0, false, MIB, 0);
        VideoSpace.check(65 * MIB, 65 * MIB, false, MIB, MIB);
        VideoSpace.check(66 * MIB, 66 * MIB, true, MIB, MIB);
        expectShortage(66 * MIB - 1, 66 * MIB, true, MIB, MIB);
        expectShortage(Long.MAX_VALUE, 65 * MIB, true, Long.MAX_VALUE, MIB);

        OutputStream full = new OutputStream() {
            public void write(int b) throws IOException { throw new IOException("provider full"); }
        };
        try (ResumeOutput out = new ResumeOutput(new BufferedOutputStream(full), null, "pipe",
                (size, extra) -> VideoSpace.check(unknown, 0, false, size, extra), new Interrupt())) {
            out.prepare(1);
            out.write(42);
        } catch (IOException expected) {
            require("provider full".equals(expected.getMessage()));
            return;
        }
        throw new AssertionError("Lost provider error on close");
    }

    static void checkProgress() {
        TransferMeter meter = new TransferMeter();
        long gib = 1024 * MIB;
        require("解压 0%".equals(meter.update("解压", false, 0, 5 * gib, 0)));
        require(meter.update("解压", false, 4 * gib, 5 * gib, 1000).contains("约剩 1 秒"));
        require("最终写入 0%".equals(meter.update("解压", true, 0, 4 * gib, 1010)));
        require(meter.update("解压", true, gib, 4 * gib, 2010).equals("最终写入 25%  1.00 GiB/秒 · 约剩 3 秒"));
        require(meter.percent() == 25);
        require(meter.update("解压", true, gib + 1, 4 * gib, 2011) == null);
        String closing = meter.update("解压", true, 4 * gib, 4 * gib, 5000);
        require(meter.percent() < 100 && closing.contains("正在保存") && !closing.contains("约剩"));
        require("解压 90%".equals(meter.update("解压", false, 9 * gib / 2, 5 * gib, 5010)));
        meter.reset();
        require("封装 0%".equals(meter.update("封装", false, 0, gib, 5020)));
    }

    public static void main(String[] args) throws Exception {
        checkProgress();
        checkVideoSpace();
        File root = new File(args[0]), video = new File(root, "android.mp4"), source = new File(root, "sample.bin");
        ResumeOutput.requireSpace(65 * MIB, MIB);
        try { ResumeOutput.requireSpace(65 * MIB - 1, MIB); throw new AssertionError(); }
        catch (IOException expected) { }
        Interrupt retry = new Interrupt() { public void bytes(long done, long total) {} };
        try (FileChannel data = FileChannel.open(source.toPath());
             FileChannel cover = FileChannel.open(new File(root, "cover.mp4").toPath())) {
            try { write(root, data, cover, video, new Interrupt()); throw new AssertionError(); }
            catch (InterruptedIOException expected) { }
            File checkpoint = ResumeOutput.location(root, "video");
            long length = ProtectedParts.logicalLength(checkpoint.length());
            require(length > 2 * MIB && length < source.length());
            write(root, data, cover, video, retry);
            require(retry.resumed == length && !checkpoint.exists());
            require(retry.sawPartialWrite && retry.writePosition == video.length());
        }
        try { extract(root, video, new Interrupt()); throw new AssertionError(); }
        catch (InterruptedIOException expected) { }
        File checkpoint = ResumeOutput.location(root, "sample.bin");
        long length = ProtectedParts.logicalLength(checkpoint.length());
        require(length > 2 * MIB && length < source.length());
        byte[] protectedData = Files.readAllBytes(checkpoint.toPath());
        require(!Arrays.equals(Arrays.copyOf(protectedData, 64), Arrays.copyOf(Files.readAllBytes(source.toPath()), 64)));
        protectedData[45] ^= 1;
        Files.write(checkpoint.toPath(), protectedData);
        try { extract(root, video, retry); throw new AssertionError(); }
        catch (IOException expected) { require(expected.getMessage().contains("断点校验失败")); }
        protectedData[45] ^= 1;
        Files.write(checkpoint.toPath(), protectedData);
        require(ArchiveEngine.highExpansion(1024 * MIB, MIB));
        require(!ArchiveEngine.highExpansion(1024 * MIB, 10 * MIB));
        require(ArchiveEngine.runnable("APP.APK") && !ArchiveEngine.runnable("a.apk.bak"));
        ArchiveEngine.Entry bad = new ArchiveEngine.Entry();
        bad.name = "C:/escape";
        try { ArchiveEngine.safeName(bad); throw new AssertionError(); }
        catch (IOException expected) { }
        bad.name = "../escape";
        try { ArchiveEngine.safeName(bad); throw new AssertionError(); }
        catch (IOException expected) { }
        Interrupt stopWriting = new Interrupt() {
            public void bytes(long done, long total) { }
            public void writing(long done, long total) {
                super.writing(done, total);
                if (done > 0) stopped = true;
            }
        };
        try { extract(root, video, stopWriting); throw new AssertionError(); }
        catch (InterruptedIOException expected) { }
        require(stopWriting.sawPartialWrite && stopWriting.writePosition < source.length());
        require(checkpoint.exists() && ProtectedParts.logicalLength(checkpoint.length()) == source.length());
        require(Arrays.equals(Files.readAllBytes(source.toPath()), extract(root, video, retry)));
        require(retry.resumed == source.length() && !checkpoint.exists());
        require(retry.sawPartialWrite && retry.writePosition == source.length());

        Interrupt direct = new Interrupt();
        try (ResumeOutput out = new ResumeOutput(new ByteArrayOutputStream(), root, "small",
                (size, extra) -> {}, direct)) {
            out.prepare(1);
            out.write(42);
        }
        require(direct.writePosition == -1);
        System.out.println("Android resumed interrupted packaging and extraction, matched all bytes and enforced the free-space reserve.");
    }
}
