package cn.directunzip.mobile;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class VideoEngine {
    interface Checkpoint {
        void prepare(long size) throws IOException;
        default boolean replaying() { return true; }
        void restoreSalt(byte[] salt) throws IOException;
    }
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final long MAX32 = 0xffffffffL;
    private static final byte[] ID = {
        0x38, 0x6e, (byte)0x81, (byte)0xef, 0x1d, (byte)0xb0, 0x4e, 0x20,
        (byte)0xaf, 0x0d, 0x29, (byte)0xe0, 0x52, (byte)0xa0, 0x73, 0x65
    };
    private static final int FTYP = 0x66747970, UUID = 0x75756964, MOOV = 0x6d6f6f76, MDAT = 0x6d646174;
    private static final int TRAK = 0x7472616b, MDIA = 0x6d646961, HDLR = 0x68646c72, VIDE = 0x76696465;

    interface Source {
        InputStream open() throws IOException;
    }

    static final class SourceEntry {
        final byte[] name;
        final long size;
        final Source source;

        SourceEntry(String name, long size, Source source) throws IOException {
            this.name = name.getBytes(StandardCharsets.UTF_8);
            if (this.name.length == 0 || this.name.length > 65535 || size < 0)
                throw new IOException("封装路径或文件大小无效：" + name);
            this.size = size;
            this.source = source;
        }

        long packedSize() { return source == null ? 0 : Math.addExact(size, 28); }
        int extraLength(boolean central) { return (central ? 28 : 20) + (source == null ? 0 : 11); }
    }

    static void create(FileChannel source, FileChannel video, String name, String code, OutputStream output,
            ArchiveEngine.Progress progress, ArchiveEngine.Cancellation cancel) throws IOException, GeneralSecurityException {
        source.position(0);
        SourceEntry file = new SourceEntry(name, source.size(), () -> new FilterInputStream(Channels.newInputStream(source)) {
            @Override public void close() { /* The caller owns the input channel. */ }
        });
        create(Collections.singletonList(file), video, code, output, progress, cancel);
    }

    static void create(List<SourceEntry> entries, FileChannel video, String code, OutputStream output,
            ArchiveEngine.Progress progress, ArchiveEngine.Cancellation cancel) throws IOException, GeneralSecurityException {
        ArchiveEngine.checkCode(code);
        long[] cover = cover(video, cancel);
        long directoryOffset = 0, directorySize = 0, totalSize = 0;
        long[] offsets = new long[entries.size()];
        java.util.Set<String> names = new java.util.HashSet<>();
        boolean hasFile = false;
        for (int index = 0; index < entries.size(); index++) {
            cancel.check();
            SourceEntry entry = entries.get(index);
            String name = new String(entry.name, StandardCharsets.UTF_8);
            String key = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
            if (!names.add(key.toLowerCase(java.util.Locale.ROOT)))
                throw new IOException("封装来源重名，请改名或分别生成视频：" + name);
            offsets[index] = directoryOffset;
            directoryOffset = Math.addExact(directoryOffset, Math.addExact(
                    30L + entry.name.length + entry.extraLength(false), entry.packedSize()));
            directorySize = Math.addExact(directorySize, 46L + entry.name.length + entry.extraLength(true));
            totalSize = Math.addExact(totalSize, entry.size);
            hasFile |= entry.source != null;
        }
        if (!hasFile) throw new IOException("文件夹内没有可加密的文件。");
        long zipSize = Math.addExact(Math.addExact(directoryOffset, directorySize), 98);
        long total = Math.addExact(cover[0], totalSize);
        if (output instanceof Checkpoint)
            ((Checkpoint)output).prepare(Math.addExact(Math.addExact(cover[0], zipSize), zipSize > MAX32 - 24 ? 32 : 24));
        long[] done = { 0 };
        int[] reported = { -1 };
        ArchiveEngine.Progress addBytes = bytes -> {
            done[0] += bytes;
            cancel.bytes(done[0], total);
            int percent = Math.min(99, (int)(done[0] * 100.0 / total));
            if (reported[0] != percent) { reported[0] = percent; progress.update(percent); }
        };
        video.position(0);
        byte[] buffer = new byte[ArchiveEngine.BLOCK];
        if (cover[1] >= 0) {
            copy(video, output, cover[1], buffer, addBytes, cancel);
            video.position(cover[1] + 4);
            big(output, cover[0] - cover[1], 4);
            addBytes.update(4);
        }
        copy(video, output, cover[0] - video.position(), buffer, addBytes, cancel);

        boolean large = zipSize > MAX32 - 24;
        big(output, large ? 1 : zipSize + 24, 4);
        big(output, UUID, 4);
        if (large) big(output, Math.addExact(zipSize, 32), 8);
        output.write(ID);
        writeSources(entries,output,code,buffer,addBytes,cancel);
        for (int index = 0; index < entries.size(); index++) {
            cancel.check();
            entry(output, entries.get(index), offsets[index], true);
        }
        little(output, 0x06064b50, 4);
        little(output, 44, 8);
        little(output, 45, 2); little(output, 45, 2);
        little(output, 0, 8);
        little(output, entries.size(), 8); little(output, entries.size(), 8);
        little(output, directorySize, 8); little(output, directoryOffset, 8);
        little(output, 0x07064b50, 4); little(output, 0, 4);
        little(output, directoryOffset + directorySize, 8); little(output, 1, 4);
        little(output, 0x06054b50, 4); little(output, 0, 4);
        little(output, Math.min(65535, entries.size()), 2); little(output, Math.min(65535, entries.size()), 2);
        little(output, Math.min(MAX32, directorySize), 4); little(output, Math.min(MAX32, directoryOffset), 4);
        little(output, 0, 2);
        cancel.check();
        output.flush();
    }

    // Keep the output stream and progress callback on one thread. Only small entries
    // are buffered, at most six per worker. Replayed salts must come from the checkpoint.
    private static void writeSources(List<SourceEntry> entries,OutputStream output,String code,byte[] buffer,
            ArchiveEngine.Progress progress,ArchiveEngine.Cancellation cancel) throws IOException,GeneralSecurityException {
        Runtime runtime=Runtime.getRuntime();
        int workers=Math.min(runtime.availableProcessors(),runtime.maxMemory() < (128L<<20) ? 2 : 4);
        ExecutorService pool=null;
        try {
            for (int index=0;index<entries.size();) {
                cancel.check();
                int count=0;
                if (workers>1 && (!(output instanceof Checkpoint) || !((Checkpoint)output).replaying())) {
                    while (count<workers*6 && index+count<entries.size() && entries.get(index+count).size<=65536) count++;
                }
                if (count<4) {
                    writeSource(entries.get(index++),output,code,buffer,progress,cancel);
                    continue;
                }
                if (pool==null) pool=Executors.newFixedThreadPool(workers);
                List<Future<ByteArrayOutputStream>> results=new java.util.ArrayList<>(count);
                for (int j=0;j<count;j++) {
                    SourceEntry source=entries.get(index+j);
                    results.add(pool.submit(()->{
                        ByteArrayOutputStream part=new ByteArrayOutputStream((int)source.size+source.name.length+128);
                        writeSource(source,part,code,new byte[(int)source.size],n->{},cancel);
                        return part;
                    }));
                }
                for (Future<ByteArrayOutputStream> result:results) {
                    ByteArrayOutputStream part=result.get();
                    cancel.check();
                    part.writeTo(output);
                    progress.update((int)entries.get(index++).size);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("操作已取消。");
        } catch (ExecutionException failed) {
            Throwable cause=failed.getCause();
            if (cause instanceof IOException) throw (IOException)cause;
            if (cause instanceof GeneralSecurityException) throw (GeneralSecurityException)cause;
            if (cause instanceof Error) throw (Error)cause;
            throw new IOException("无法封装文件。",cause);
        } finally {
            if (pool!=null) ArchiveEngine.join(pool);
        }
    }

    private static void writeSource(SourceEntry source,OutputStream output,String code,byte[] buffer,
            ArchiveEngine.Progress progress,ArchiveEngine.Cancellation cancel) throws IOException,GeneralSecurityException {
        cancel.check();
        entry(output,source,0,false);
        if (source.source!=null) {
            try (InputStream input=source.source.open()) {
                encrypt(input,source.size,output,code,buffer,progress,cancel);
            }
        }
    }

    private static void entry(OutputStream output, SourceEntry entry, long offset, boolean central) throws IOException {
        boolean directory = entry.source == null;
        little(output, central ? 0x02014b50 : ArchiveEngine.LOCAL, 4);
        if (central) little(output, 45, 2);
        little(output, 45, 2); little(output, directory ? 0x800 : 0x801, 2); little(output, directory ? 0 : 99, 2);
        little(output, 0x00210000, 4); little(output, 0, 4);
        little(output, MAX32, 4); little(output, MAX32, 4);
        little(output, entry.name.length, 2); little(output, entry.extraLength(central), 2);
        if (central) {
            little(output, 0, 6); little(output, directory ? 0x10 : 0x20, 4); little(output, MAX32, 4);
        }
        output.write(entry.name);
        little(output, 1, 2); little(output, central ? 24 : 16, 2);
        little(output, entry.size, 8); little(output, entry.packedSize(), 8);
        if (central) little(output, offset, 8);
        if (directory) return;
        little(output, 0x9901, 2); little(output, 7, 2); little(output, 2, 2);
        output.write('A'); output.write('E'); output.write(3);
        little(output, 0, 2);
    }

    private static void encrypt(InputStream file, long size, OutputStream output, String code, byte[] buffer,
            ArchiveEngine.Progress progress, ArchiveEngine.Cancellation cancel) throws IOException, GeneralSecurityException {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        if (output instanceof Checkpoint) ((Checkpoint)output).restoreSalt(salt);
        byte[] key = ArchiveEngine.keys(code, salt, 66);
        try {
            ArchiveEngine.Counter counter = new ArchiveEngine.Counter(Arrays.copyOf(key, 32),size);
            Mac auth = Mac.getInstance("HmacSHA1");
            auth.init(new SecretKeySpec(key, 32, 32, "HmacSHA1"));
            output.write(salt);
            output.write(key, 64, 2);
            for (long remaining = size; remaining > 0; ) {
                cancel.check();
                int count = (int)Math.min(buffer.length, remaining);
                for (int filled = 0; filled < count; ) {
                    cancel.check();
                    int read = file.read(buffer, filled, count - filled);
                    if (read <= 0) throw new IOException("封装时源文件大小发生变化。");
                    filled += read;
                }
                counter.apply(buffer, count);
                auth.update(buffer, 0, count);
                output.write(buffer, 0, count);
                remaining -= count;
                progress.update(count);
            }
            cancel.check();
            if (file.read() != -1) throw new IOException("封装时源文件大小发生变化。");
            output.write(auth.doFinal(), 0, 10);
        } finally {
            Arrays.fill(key, (byte)0);
            Arrays.fill(buffer,0,(int)Math.min(size,buffer.length),(byte)0);
        }
    }

    private static void copy(FileChannel file, OutputStream output, long length, byte[] buffer,
            ArchiveEngine.Progress progress, ArchiveEngine.Cancellation cancel) throws IOException {
        while (length > 0) {
            cancel.check();
            int count = (int)Math.min(buffer.length, length);
            ArchiveEngine.read(file, buffer, 0, count);
            output.write(buffer, 0, count);
            progress.update(count);
            length -= count;
        }
    }

    static long coverLength(FileChannel file, ArchiveEngine.Cancellation task) throws IOException {
        return cover(file,task)[0];
    }

    static long estimate(List<SourceEntry> items, long coverBytes, int videos) {
        long total = Math.multiplyExact(Math.addExact(coverBytes,130L), videos);
        for (SourceEntry item : items)
            total = Math.addExact(total, Math.addExact(item.packedSize(),
                    76L + 2 * item.name.length + item.extraLength(false) + item.extraLength(true)));
        return total;
    }

    interface PartSink { OutputStream open(int number) throws IOException; }

    static int split(InputStream input, long length, long limit, PartSink sink, ArchiveEngine.Cancellation task)
            throws IOException {
        if (limit <= 0) throw new IOException("分卷大小无效。");
        if (length <= limit) return 0;
        byte[] buffer = new byte[ArchiveEngine.BLOCK];
        int count = 0;
        while (length > 0) {
            task.check();
            try (OutputStream out = sink.open(++count)) {
                for (long left = Math.min(length, limit); left > 0; ) {
                    task.check();
                    int n = input.read(buffer,0,(int)Math.min(buffer.length,left));
                    if (n <= 0) throw new IOException("封装文件读取不完整。");
                    out.write(buffer,0,n);
                    left -= n;
                    length -= n;
                }
            }
        }
        return count;
    }

    private static long[] cover(FileChannel file, ArchiveEngine.Cancellation cancel) throws IOException {
        boolean video = false, media = false;
        long end = file.size(), start = 0, openEnd = -1;
        while (start < end) {
            cancel.check();
            if (video && media && end - start >= 4 && ArchiveEngine.i32(ArchiveEngine.at(file, start, 4), 0) == ArchiveEngine.LOCAL) {
                ArchiveEngine.Package archive = ArchiveEngine.inspect(file, cancel);
                if (archive.start == start) break;
            }
            Box box = box(file, start, end);
            if (start == 0 && box.type != FTYP) throw new IOException("请选择有效的 MP4 封面。");
            if (box.type == UUID && video && media && box.end == end && box.end - box.data >= ID.length + 4
                    && Arrays.equals(ID, ArchiveEngine.at(file, box.data, ID.length))) break;
            if (box.type == MOOV && hasVideo(file, box, cancel)) video = true;
            if (box.type == MDAT && box.end > box.data) media = true;
            if (box.openEnd) {
                if (box.end - start > MAX32) throw new IOException("这个封面 MP4 的末尾数据块需要显式长度。");
                openEnd = start;
            }
            start = box.end;
        }
        if (!video || !media) throw new IOException("封面 MP4 缺少视频轨道或媒体数据。");
        return new long[] { start, openEnd };
    }

    private static boolean hasVideo(FileChannel file, Box movie, ArchiveEngine.Cancellation cancel) throws IOException {
        for (long t = movie.data; t < movie.end; ) {
            cancel.check();
            Box track = box(file, t, movie.end);
            if (track.type == TRAK) {
                for (long m = track.data; m < track.end; ) {
                    cancel.check();
                    Box media = box(file, m, track.end);
                    if (media.type == MDIA) {
                        for (long h = media.data; h < media.end; ) {
                            cancel.check();
                            Box handler = box(file, h, media.end);
                            if (handler.type == HDLR && handler.end - handler.data >= 12
                                    && be(ArchiveEngine.at(file, handler.data + 8, 4), 0) == VIDE) return true;
                            h = handler.end;
                        }
                    }
                    m = media.end;
                }
            }
            t = track.end;
        }
        return false;
    }

    private static final class Box {
        int type;
        long data, end;
        boolean openEnd;
    }

    private static Box box(FileChannel file, long offset, long end) throws IOException {
        if (end - offset < 8) throw new IOException("MP4 数据块不完整。");
        byte[] header = ArchiveEngine.at(file, offset, 8);
        long size = be(header, 0) & MAX32;
        Box result = new Box();
        result.type = be(header, 4);
        int width = 8;
        if (size == 1) {
            if (end - offset < 16) throw new IOException("MP4 长度记录不完整。");
            byte[] extended = ArchiveEngine.at(file, offset + 8, 8);
            size = ((long)be(extended, 0) << 32) | (be(extended, 4) & MAX32);
            width = 16;
        } else if (size == 0) {
            size = end - offset;
            result.openEnd = true;
        }
        if (size < width || size > end - offset) throw new IOException("MP4 数据块长度无效。");
        result.data = offset + width; result.end = offset + size;
        return result;
    }

    private static int be(byte[] b, int p) {
        return (b[p] & 255) << 24 | (b[p + 1] & 255) << 16 | (b[p + 2] & 255) << 8 | b[p + 3] & 255;
    }

    private static void little(OutputStream output, long value, int bytes) throws IOException {
        for (int i = 0; i < bytes; i++) output.write((int)(value >>> (i * 8)) & 255);
    }

    private static void big(OutputStream output, long value, int bytes) throws IOException {
        for (int i = bytes - 1; i >= 0; i--) output.write((int)(value >>> (i * 8)) & 255);
    }
}
