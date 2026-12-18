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
        long resumed;
        public void check() throws IOException {
            if (stopped) throw new InterruptedIOException();
        }
        public void bytes(long done, long total) { if (done > 2 * MIB) stopped = true; }
        public void resuming(long size) { resumed = size; }
    }

    static void require(boolean ok) { if (!ok) throw new AssertionError(); }

    static void write(File root, FileChannel input, FileChannel cover, File video, Interrupt job) throws Exception {
        try (ResumeOutput out = new ResumeOutput(new FileOutputStream(video), root, "video",
                (size, extra) -> require(size + (size / (512 * 1024) + 1) * 28 >= extra && extra > MIB), job)) {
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

    public static void main(String[] args) throws Exception {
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
        require(Arrays.equals(Files.readAllBytes(source.toPath()), extract(root, video, retry)));
        require(retry.resumed == length && !checkpoint.exists());
        System.out.println("Android resumed interrupted packaging and extraction, matched all bytes and enforced the free-space reserve.");
    }
}
