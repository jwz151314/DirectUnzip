package cn.directunzip.mobile;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;

final class ArchiveEngine {
    static final int BLOCK = 128 * 1024;
    static final int MAX_CODE_BYTES = 4096;
    static final int LOCAL = 0x04034b50;
    private static final int CENTRAL = 0x02014b50;
    private static final int END = 0x06054b50;
    private static final int END64 = 0x06064b50;
    private static final int LOCATOR = 0x07064b50;
    private static final long MAX32 = 0xffffffffL;

    interface Cancellation {
        void check() throws IOException;
        default void bytes(long done, long total) { }
        default void resuming(long size) { }
        default void writing(long done, long total) { }
    }
    interface Progress { void update(int percent); }
    interface OutputTree {
        // Only staged, independent file outputs may be written concurrently.
        default boolean direct() { return false; }
        void directory(String path) throws IOException;
        OutputStream file(String path) throws IOException;
    }

    static final class WrongCode extends IOException {
        static final String HINT="解压码错误，请检查大小写和前后空格后重试。";
        WrongCode() { super(HINT); }
    }

    static void checkCode(String code) throws IOException {
        if (code == null || code.isEmpty() || code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES)
            throw new IOException("请输入有效的单行解压码。");
        for (int i = 0; i < code.length(); i++)
            if (Character.isISOControl(code.charAt(i)))
                throw new IOException("解压码中有不受支持的控制字符。");
    }

    static final class Entry {
        String name;
        long local, data, packed, size, crc;
        int flags, method, headerMethod, keyBytes, aesVersion;
        boolean directory, link;
        boolean encrypted() { return (flags & 1) != 0; }
    }

    static final class Package {
        final List<Entry> items = new ArrayList<>();
        boolean mp4, zip64, encrypted, unsupported, hiddenDirectory;
        String nativeFormat;
        long end, start, total;
        String format() { return nativeFormat != null ? nativeFormat : (mp4 ? "MP4 内嵌 " : "") + (zip64 ? "ZIP64" : "ZIP"); }
    }

    static String formatHint(String label, Package archive) {
        if (archive.format().contains("卷")) return "";
        String ext = archive.mp4 ? ".mp4" : archive.nativeFormat == null ? ".zip" :
                "7z".equals(archive.nativeFormat) ? ".7z" : ".rar";
        return label.toLowerCase(Locale.ROOT).endsWith(ext) ? "" : "后缀不符，实际识别为 " + archive.format() + "。无需改名。";
    }

    static void select(Package archive, Set<String> selected) throws IOException {
        if (selected == null) return;
        archive.items.removeIf(entry -> !selected.contains(entry.name));
        if (archive.items.isEmpty() || archive.items.size() != selected.size())
            throw new IOException("所选文件已变化，请重新选择。");
        archive.total = 0;
        archive.encrypted = false;
        for (Entry entry : archive.items) {
            archive.total = Math.addExact(archive.total, entry.size);
            archive.encrypted |= entry.encrypted();
        }
    }

    static String matchingRoot(Package archive, String name) throws IOException {
        String prefix = name.endsWith(".封装") ? name.substring(0, name.length() - 3) : name;
        String root = null;
        for (Entry entry : archive.items) {
            String path = safeName(entry);
            int slash = path.indexOf('/');
            if (slash < 0 && !entry.directory) return null;
            String first = slash < 0 ? path : path.substring(0, slash);
            if (root != null && !first.equals(root)) return null;
            if (!first.equalsIgnoreCase(name) && !first.equalsIgnoreCase(prefix)) return null;
            root = first;
        }
        return root;
    }

    // Unlike wrapped archives, APKs end at the ZIP comment. Never search a whole
    // multi-gigabyte file when a game directory contains a corrupt installation.
    static Package inspectApk(FileChannel file,Cancellation cancel) throws IOException {
        long size=file.size();
        int length=(int)Math.min(size,22+65535);
        byte[] tail=at(file,size-length,length);
        for(int i=length-22;i>=0;i--) {
            if(i32(tail,i)==END && i+22+u16(tail,i+20)==length)
                return candidate(file,size-length+i,size,false,true,cancel);
        }
        throw new ZipException("未找到 APK 目录。");
    }

    static Package inspect(FileChannel file, Cancellation cancel) throws IOException {
        long size = file.size();
        boolean mp4 = size >= 8 && i32(at(file, 0, 8), 4) == 0x70797466;
        byte[] block = new byte[1024 * 1024 + 3];
        for (long end = size; end > 0; ) {
            cancel.check();
            long start = Math.max(0, end - block.length);
            int length = (int)(end - start);
            file.position(start);
            read(file, block, 0, length);
            for (int i = length - 4; i >= 0; i--) {
                if (block[i] != 0x50 || i32(block, i) != END) continue;
                cancel.check();
                try { return candidate(file, start + i, size, mp4, false, cancel); }
                catch (ZipException | EOFException | CharacterCodingException | ArithmeticException ignored) { }
            }
            end = start == 0 ? 0 : start + 3;
        }
        throw new ZipException(mp4 ? "这段 MP4 中没有找到完整的 ZIP 压缩包。" : "没有找到完整的 ZIP 或 ZIP64 压缩包。");
    }

    private static Package candidate(FileChannel file, long endOffset, long size, boolean mp4, boolean apk,
            Cancellation cancel) throws IOException {
        byte[] end = at(file, endOffset, 22);
        long archiveEnd = Math.addExact(endOffset, 22L + u16(end, 20));
        require(archiveEnd <= size && u16(end, 4) == 0 && u16(end, 6) == 0 && u16(end, 8) == u16(end, 10));
        long count = u16(end, 10), dirSize = u32(end, 12), dirOffset = u32(end, 16), dirEnd = endOffset;
        byte[] locator = endOffset >= 20 ? at(file, endOffset - 20, 20) : new byte[20];
        boolean zip64 = i32(locator, 0) == LOCATOR;
        long recorded64 = 0;
        if (zip64) {
            require(u32(locator, 4) == 0 && u32(locator, 16) == 1);
            recorded64 = l64(locator, 8);
            dirEnd = find64(file, endOffset - 20, recorded64);
            byte[] record = at(file, dirEnd, 56);
            require(u32(record, 16) == 0 && u32(record, 20) == 0);
            count = l64(record, 32);
            require(l64(record, 24) == count);
            dirSize = l64(record, 40); dirOffset = l64(record, 48);
        } else require(count < 65535 && dirSize != MAX32 && dirOffset != MAX32);
        require(dirSize <= dirEnd && dirOffset <= dirEnd - dirSize && count <= dirSize / 46
                && count <= Integer.MAX_VALUE && (count > 0 || dirSize == 0));
        long dirStart = dirEnd - dirSize, base = dirStart - dirOffset;
        require(!zip64 || dirEnd - recorded64 == base);
        Package result = new Package();
        result.mp4 = mp4; result.zip64 = zip64; result.end = archiveEnd; result.start = dirStart;
        DirectoryWindow directory = new DirectoryWindow(file,dirEnd);
        long cursor = dirStart;
        for (int i = 0; i < count; i++) {
            cancel.check();
            require(dirEnd - cursor >= 46);
            byte[] header = directory.read(cursor,46);
            require(i32(header, 0) == CENTRAL);
            int n = u16(header, 28), x = u16(header, 30);
            long next = Math.addExact(cursor, 46L + n + x + u16(header, 32));
            require(n > 0 && next <= dirEnd);
            byte[] name = directory.read(cursor+46,n);
            Entry entry = entry(header, name, directory.read(cursor+46+n,x),apk);
            entry.local = Math.addExact(base, entry.local);
            require(entry.local >= 0 && dirStart - entry.local >= 30 + n);
            byte[] local = at(file, entry.local, 30 + n);
            require(i32(local, 0) == LOCAL && u16(local, 6) == entry.flags
                    && u16(local, 8) == entry.headerMethod && u16(local, 26) == n);
            entry.data = Math.addExact(entry.local, 30L + n + u16(local, 28));
            require(entry.data <= dirStart && entry.packed <= dirStart - entry.data);
            for (int j=0;j<n;j++) require(name[j]==local[30+j]);
            require(entry.keyBytes == 0 || entry.packed >= entry.keyBytes / 2 + 12);
            result.items.add(entry);
            result.start = Math.min(result.start, entry.local);
            result.encrypted |= entry.encrypted();
            result.unsupported |= entry.link || (entry.directory && (entry.encrypted() || entry.size != 0))
                    || (entry.encrypted() && entry.keyBytes == 0) || (entry.flags & 0x2040) != 0
                    || (!entry.directory && entry.method != 0 && entry.method != 8);
            if (!entry.directory) result.total = Math.addExact(result.total, entry.size);
            cursor = next;
        }
        if (cursor != dirEnd) {
            require(dirEnd - cursor >= 6);
            byte[] signature = at(file, cursor, 6);
            require(i32(signature, 0) == 0x05054b50 && dirEnd - cursor == 6 + u16(signature, 4));
        }
        return result;
    }

    // Local header checks seek away from the central directory after every entry.
    private static final class DirectoryWindow {
        private final FileChannel file;
        private final long end;
        private long start;
        private byte[] data=new byte[0];
        DirectoryWindow(FileChannel file,long end) {this.file=file;this.end=end;}
        byte[] read(long offset,int length) throws IOException {
            if (length==0) return new byte[0];
            if (offset<start || offset-start>data.length-length) {
                start=offset;
                data=at(file,offset,(int)Math.min(65536,end-offset));
            }
            int pos=(int)(offset-start);
            return Arrays.copyOfRange(data,pos,pos+length);
        }
    }

    private static long find64(FileChannel file, long end, long recorded) throws IOException {
        if (is64(file, recorded, end)) return recorded;
        if (is64(file, end - 56, end)) return end - 56;
        long start = Math.max(0, end - 1024 * 1024);
        byte[] block = at(file, start, (int)(end - start));
        for (int i = block.length - 56; i >= 0; i--)
            if (i32(block, i) == END64 && l64(block, i + 4) == end - start - i - 12) return start + i;
        throw new ZipException("无效的 ZIP64 目录。");
    }

    private static boolean is64(FileChannel file, long offset, long end) throws IOException {
        if (offset < 0 || offset > end - 56) return false;
        byte[] h = at(file, offset, 12);
        return i32(h, 0) == END64 && l64(h, 4) == end - offset - 12;
    }

    private static Entry entry(byte[] h, byte[] name, byte[] extra,boolean apk) throws IOException {
        Entry e = new Entry();
        e.flags = u16(h, 8); e.headerMethod = e.method = u16(h, 10);
        e.crc = u32(h, 16); e.packed = u32(h, 20); e.size = u32(h, 24); e.local = u32(h, 42);
        long disk = u16(h, 34), attrs = u32(h, 38);
        int unix = h[5] == 3 ? (int)(attrs >>> 16) & 0xf000 : 0;
        e.link = (attrs >>> 28) == 0xa || (unix != 0 && unix != 0x4000 && unix != 0x8000) || (attrs & 0x400) != 0;
        boolean got64 = false;
        String unicodeName = null;
        for (int p = 0; p < extra.length; ) {
            // Some APK writers leave up to three zero alignment bytes after the last extra field.
            if (apk && extra.length-p<4) {
                while (p<extra.length) require(extra[p++]==0);
                break;
            }
            require(extra.length - p >= 4);
            int type = u16(extra, p), k = p + 4, end = k + u16(extra, p + 2);
            require(end <= extra.length);
            if (type == 1 && !got64) {
                got64 = true;
                if (e.size == MAX32) { require(end - k >= 8); e.size = l64(extra, k); k += 8; }
                if (e.packed == MAX32) { require(end - k >= 8); e.packed = l64(extra, k); k += 8; }
                if (e.local == MAX32) { require(end - k >= 8); e.local = l64(extra, k); k += 8; }
                if (disk == 65535) { require(end - k >= 4); disk = u32(extra, k); }
            } else if (type == 0x9901 && e.headerMethod == 99) {
                require(end - k >= 7 && extra[k + 2] == 'A' && extra[k + 3] == 'E'
                        && e.encrypted() && e.keyBytes == 0);
                int strength = extra[k + 4];
                e.aesVersion = u16(extra, k);
                require(strength >= 1 && strength <= 3 && (e.aesVersion == 1 || e.aesVersion == 2));
                e.keyBytes = 8 + 8 * strength;
                e.method = u16(extra, k + 5);
            } else if (type == 0x7075 && end - k >= 5 && extra[k] == 1) {
                CRC32 crc = new CRC32();
                crc.update(name);
                if (u32(extra, k + 1) == crc.getValue()) {
                    try { unicodeName = utf8(extra, k + 5, end - k - 5); }
                    catch (CharacterCodingException ignored) { }
                }
            }
            p = end;
        }
        require(disk == 0 && (got64 || e.size != MAX32 && e.packed != MAX32 && e.local != MAX32));
        require(e.headerMethod != 99 || e.keyBytes != 0);
        e.name = (e.flags & 0x800) != 0 ? utf8(name, 0, name.length)
                : unicodeName != null ? unicodeName : new String(name, Charset.forName("IBM437"));
        e.directory = e.name.endsWith("/") || e.name.endsWith("\\") || (attrs & 16) != 0 || unix == 0x4000;
        return e;
    }

    static boolean highExpansion(long clearSize, long inputSize) {
        return clearSize >= 1024L * 1024 * 1024 && clearSize / Math.max(inputSize, 1) >= 1000;
    }

    static boolean runnable(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) return false;
        switch (name.substring(dot).toLowerCase(Locale.ROOT)) {
            case ".exe": case ".msi": case ".scr": case ".apk": case ".cmd": case ".bat":
            case ".ps1": case ".vbs": case ".js": case ".lnk": case ".com": case ".sh":
                return true;
            default: return false;
        }
    }

    static void extract(FileChannel file, Package archive, String code, OutputTree target,
            Progress progress, Cancellation cancel) throws IOException, GeneralSecurityException {
        if (archive.unsupported) throw new IOException("包内包含暂不支持的加密、压缩方式或链接。");
        if (archive.encrypted && (code == null || code.isEmpty())) throw new IOException("请输入解压码。");
        List<String> paths = new ArrayList<>(archive.items.size());
        Set<String> files = new HashSet<>();
        for (Entry entry : archive.items) {
            cancel.check();
            String path = safeName(entry);
            if (!entry.directory && !files.add(path.toLowerCase(Locale.ROOT)))
                throw new IOException("压缩包内有重名文件。");
            paths.add(path);
        }

        int useful = 0, filesToWrite = 0;
        for (Entry entry : archive.items) if (!entry.directory) {
            filesToWrite++;
            if (entry.size >= 65536) useful++;
        }
        if (filesToWrite >= 16) useful = filesToWrite;
        Runtime runtime = Runtime.getRuntime();
        int cores = runtime.availableProcessors();
        boolean constrained = cores <= 2 || runtime.maxMemory() < (128L << 20);
        int workers = target.direct() && (archive.total >= (4L << 20) || filesToWrite >= 16)
                ? Math.max(1, Math.min(useful, Math.min(cores, constrained ? 2 : 4))) : 1;
        int block = archive.total < (1L << 20) ? 32768 : constrained ? 65536 : workers > 1 ? BLOCK : 262144;
        Extraction job = new Extraction(archive.total, progress, cancel);
        if (workers == 1) {
            boolean pipeline = target.direct() && archive.total >= (8L << 20);
            ExecutorService writer = pipeline ? Executors.newSingleThreadExecutor() : null;
            Inflater decoder=new Inflater(true);
            try {
                byte[] buffer = new byte[block];
                for (int i = 0; i < paths.size(); i++)
                    job.copy(file, archive.items.get(i), code, target, paths.get(i), buffer, writer, decoder);
            } finally {
                decoder.end();
                if (writer != null) join(writer);
            }
        } else {
            ExecutorService pool = Executors.newFixedThreadPool(workers);
            try {
                for (int worker = 0; worker < workers; worker++) {
                    pool.execute(() -> {
                        Inflater decoder=new Inflater(true);
                        try {
                            byte[] buffer = new byte[block];
                            int i;
                            while (job.failure.get() == null && (i = job.next()) < paths.size())
                                job.copy(file, archive.items.get(i), code, target, paths.get(i), buffer, null, decoder);
                        } catch (Throwable failure) { job.failure.compareAndSet(null, failure); }
                        finally { decoder.end(); }
                    });
                }
            } finally { join(pool); }
            Throwable error = job.failure.get();
            if (error instanceof GeneralSecurityException) throw (GeneralSecurityException)error;
            if (error != null) throw asIOException(error);
        }
    }

    // Never close a provider stream or delete staging until its worker has stopped.
    static void join(ExecutorService pool) throws IOException {
        pool.shutdown();
        boolean interrupted = false;
        while (!pool.isTerminated()) {
            try { pool.awaitTermination(1, TimeUnit.SECONDS); }
            catch (InterruptedException ex) { interrupted = true; }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("操作已取消。");
        }
    }

    private static IOException asIOException(Throwable error) {
        if (error instanceof Error) throw (Error)error;
        if (error instanceof RuntimeException) throw (RuntimeException)error;
        return error instanceof IOException ? (IOException)error : new IOException(error);
    }

    private static void finishWrite(Future<?> write) throws IOException {
        if (write == null) return;
        boolean interrupted = false;
        try {
            for (;;) {
                try { write.get(); break; }
                catch (InterruptedException ex) { interrupted = true; }
                catch (ExecutionException ex) { throw asIOException(ex.getCause()); }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
        if (interrupted) throw new InterruptedIOException("操作已取消。");
    }

    private static final class Extraction {
        final long total;
        final Progress progress;
        final Cancellation cancel;
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        private long done;
        private int reported = -1, index;

        Extraction(long total, Progress progress, Cancellation cancel) {
            this.total = total;
            this.progress = progress;
            this.cancel = cancel;
        }

        synchronized int next() { return index++; }

        synchronized void advance(int count) {
            done += count;
            cancel.bytes(done, total);
            int percent = Math.min(99, (int)(done * 100.0 / total));
            if (percent != reported) { progress.update(percent); reported = percent; }
        }

        void copy(FileChannel file, Entry entry, String code, OutputTree target, String path,
                byte[] buffer, ExecutorService writer, Inflater decoder) throws IOException, GeneralSecurityException {
            cancel.check();
            if (entry.directory) {
                synchronized (target) { target.directory(path); }
                return;
            }
            Packed packed = new Packed(file, entry, code);
            Inflater inflater = entry.method == 8 ? decoder : null;
            int inputBlock = (int)Math.max(1,Math.min(entry.packed,Math.min(BLOCK,buffer.length)));
            try (InputStream unpacked = inflater == null ? packed : new InflaterInputStream(packed, inflater, inputBlock);
                 OutputStream output = open(target, path)) {
                CRC32 crc = new CRC32();
                long written = 0;
                byte[] spare = writer != null && entry.size >= (8L << 20) ? new byte[buffer.length] : null;
                Future<?> pending = null;
                try {
                    while (true) {
                        cancel.check();
                        if (failure.get() != null) return;
                        int count = unpacked.read(buffer);
                        if (count < 0) break;
                        if (count > entry.size - written) throw new IOException("解压数据超出记录大小。");
                        if (spare != null) {
                            finishWrite(pending);
                            byte[] chunk = buffer;
                            pending = writer.submit(() -> { output.write(chunk, 0, count); return null; });
                        } else output.write(buffer, 0, count);
                        if (entry.aesVersion != 2) crc.update(buffer, 0, count);
                        written += count;
                        advance(count);
                        if (spare != null) {
                            byte[] swap = buffer;
                            buffer = spare;
                            spare = swap;
                        }
                    }
                } finally { finishWrite(pending); }
                packed.verify(cancel);
                if (written != entry.size || (entry.aesVersion != 2 && crc.getValue() != entry.crc))
                    throw new IOException("文件校验失败：" + entry.name);
            } finally { if (inflater != null) inflater.reset(); }
        }

        private OutputStream open(OutputTree target, String path) throws IOException {
            synchronized (target) { return target.file(path); }
        }
    }

    static Package verifyVideo(FileChannel file, String code, Progress progress, Cancellation cancel)
            throws IOException, GeneralSecurityException {
        Package archive = inspect(file, cancel);
        if (!archive.mp4 || !archive.encrypted || archive.unsupported)
            throw new IOException("未找到可验证的加密视频封装。");
        verifyContents(file, archive, code, progress, cancel);
        return archive;
    }

    static void verifyContents(FileChannel file, Package archive, String code, Progress progress, Cancellation cancel)
            throws IOException, GeneralSecurityException {
        OutputStream discard = new OutputStream() {
            @Override public void write(int value) { }
            @Override public void write(byte[] data, int offset, int length) { }
        };
        extract(file, archive, code, new OutputTree() {
            @Override public void directory(String path) { }
            @Override public boolean direct() { return archive.items.size() >= 16; }
            @Override public OutputStream file(String path) { return discard; }
        }, progress, cancel);
        cancel.check();
    }

    static Set<String> recoverable(FileChannel file, Package archive, String password, Cancellation cancel)
            throws IOException, GeneralSecurityException {
        if (archive.nativeFormat != null || archive.unsupported || highExpansion(archive.total,file.size()))
            throw new IOException("仅支持目录完好、压缩比例正常的 ZIP 或 MP4 内嵌 ZIP。");
        if (archive.encrypted && password.isEmpty()) throw new IOException("请先填写解压码。");
        Set<String> names = new HashSet<>(), good = new HashSet<>();
        for (Entry entry : archive.items) {
            cancel.check();
            if (entry.directory) continue;
            if (!names.add(safeName(entry).toLowerCase(Locale.ROOT))) throw new IOException("存在重名文件。");
            Package one = new Package();
            one.items.add(entry);
            one.total = entry.size;
            one.encrypted = entry.encrypted();
            try { verifyContents(file,one,password,p -> {},cancel); }
            catch (WrongCode e) { throw e; }
            catch (IOException e) { cancel.check(); continue; }
            good.add(entry.name);
        }
        cancel.check();
        if (good.isEmpty()) throw new IOException("未找到校验通过的文件。");
        return good;
    }

    static String safeName(Entry e) throws IOException {
        if (e.name.length() >= 2 && Character.isLetter(e.name.charAt(0)) && e.name.charAt(1) == ':')
            throw new IOException("压缩包内路径不能包含盘符。");
        String path = e.name.replace('\\', '/');
        if (e.directory && path.endsWith("/")) path = path.substring(0, path.length() - 1);
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.indexOf('\0') >= 0)
                throw new IOException("包内文件名无效：" + e.name);
        }
        return path;
    }

    static byte[] keys(String code, byte[] salt, int size) throws GeneralSecurityException {
        // Android 8+ provides WinZip's PBKDF2-HMAC-SHA1 with UTF-8 passwords.
        char[] input = code.toCharArray();
        javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(input, salt, 1000, size * 8);
        Arrays.fill(input, '\0');
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded();
        } finally { spec.clearPassword(); }
    }

    static final class Counter {
        final Cipher cipher;
        final byte[] counters, mask;
        long next = 1;

        Counter(byte[] key, long size) throws GeneralSecurityException {
            int capacity = ((int)Math.min(BLOCK,Math.max(1,size)) + 15) & ~15;
            counters = new byte[capacity];
            mask = new byte[capacity];
            cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        }

        void apply(byte[] data, int count) throws IOException {
            int length = (count + 15) & ~15;
            for (int i = 0; i < length; i += 16) {
                long value = next++;
                for (int k = 0; k < 8; k++) counters[i + k] = (byte)(value >>> (k * 8));
            }
            try { cipher.doFinal(counters, 0, length, mask, 0); }
            catch (GeneralSecurityException error) { throw new IOException("无法处理 AES 数据。", error); }
            for (int i = 0; i < count; i++) data[i] ^= mask[i];
        }
    }

    private static final class Packed extends InputStream {
        final FileChannel file;
        final Mac auth;
        final Counter counter;
        final byte[] data;
        long remaining, position;
        int buffered, used;

        Packed(FileChannel file, Entry entry, String code) throws IOException, GeneralSecurityException {
            this.file = file;
            position = entry.data;
            remaining = entry.packed;
            if (entry.keyBytes == 0) { auth = null; counter = null; data = null; return; }
            int bits = entry.keyBytes, saltLength = bits / 2;
            byte[] header = new byte[saltLength + 2];
            readAt(header, 0, header.length);
            byte[] key = keys(code, Arrays.copyOf(header, saltLength), bits * 2 + 2);
            try {
                if (((header[saltLength] ^ key[bits * 2]) | (header[saltLength + 1] ^ key[bits * 2 + 1])) != 0)
                    throw new WrongCode();
                counter = new Counter(Arrays.copyOf(key, bits),remaining);
                auth = Mac.getInstance("HmacSHA1");
                auth.init(new SecretKeySpec(key, bits, bits, "HmacSHA1"));
            } finally { Arrays.fill(key, (byte)0); }
            remaining -= saltLength + 12;
            data = new byte[(int)Math.min(BLOCK,remaining)];
        }

        @Override public int read() throws IOException {
            byte[] single = new byte[1];
            return read(single, 0, 1) < 0 ? -1 : single[0] & 255;
        }

        @Override public int read(byte[] output, int offset, int count) throws IOException {
            if (count == 0) return 0;
            if (auth == null) {
                if (remaining == 0) return -1;
                int length = (int)Math.min(remaining, count);
                readAt(output, offset, length);
                remaining -= length;
                return length;
            }
            if (used == buffered) {
                if (remaining == 0) return -1;
                int n = (int)Math.min(remaining, data.length);
                boolean direct = offset == 0 && count >= n;
                byte[] block = direct ? output : data;
                readAt(block, 0, n);
                auth.update(block, 0, n);
                counter.apply(block, n);
                remaining -= n;
                if (direct) return n;
                buffered = n;
                used = 0;
            }
            int length = Math.min(count, buffered - used);
            System.arraycopy(data, used, output, offset, length);
            used += length;
            return length;
        }

        // Each ZIP member has its own cursor even though the descriptor is shared.
        private void readAt(byte[] bytes, int offset, int count) throws IOException {
            ByteBuffer buffer = ByteBuffer.wrap(bytes, offset, count);
            while (buffer.hasRemaining()) {
                int n = file.read(buffer, position);
                if (n <= 0) throw new EOFException("数据不完整。");
                position += n;
            }
        }

        void verify(Cancellation cancel) throws IOException {
            if (auth == null) {
                if (remaining != 0) throw new IOException("压缩数据长度不符。");
                return;
            }
            while (remaining > 0) {
                cancel.check();
                int count = (int)Math.min(remaining, data.length);
                readAt(data, 0, count);
                auth.update(data, 0, count);
                remaining -= count;
            }
            byte[] expected = new byte[10];
            readAt(expected, 0, expected.length);
            if (!MessageDigest.isEqual(expected, Arrays.copyOf(auth.doFinal(), expected.length)))
                throw new IOException("加密数据校验失败。");
        }
    }

    static void read(FileChannel file, byte[] bytes, int offset, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(bytes, offset, length);
        while (buffer.hasRemaining()) if (file.read(buffer) < 0) throw new EOFException("数据不完整。");
    }

    static byte[] at(FileChannel file, long offset, int length) throws IOException {
        if (offset < 0 || offset > file.size() - length) throw new EOFException();
        byte[] bytes = new byte[length];
        file.position(offset);
        read(file, bytes, 0, length);
        return bytes;
    }

    static String utf8(byte[] bytes, int offset, int length) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, offset, length)).toString();
    }

    private static void require(boolean condition) throws ZipException {
        if (!condition) throw new ZipException("无效的 ZIP 目录。");
    }

    static int u16(byte[] b, int p) { return (b[p] & 255) | ((b[p + 1] & 255) << 8); }
    static int i32(byte[] b, int p) { return u16(b, p) | (u16(b, p + 2) << 16); }
    static long u32(byte[] b, int p) { return i32(b, p) & MAX32; }
    static long l64(byte[] b, int p) throws ZipException {
        long n = u32(b, p) | (u32(b, p + 4) << 32);
        require(n >= 0);
        return n;
    }
}
