package cn.directunzip.mobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

final class NativeArchiveReader {
    private final File engine, source;
    private final String type;
    private final int volumes;
    private final long length;

    NativeArchiveReader(File engine, File source, String type) {
        this(engine, source, type, 1, source.length());
    }

    NativeArchiveReader(File engine, File source, String type, int volumes, long length) {
        this.volumes = volumes;
        this.length = length;
        this.engine = engine;
        this.source = source;
        this.type = type;
    }

    static String detect(FileChannel input) throws IOException {
        if (input.size() < 8) return null;
        byte[] signature = ArchiveEngine.at(input, 0, 8);
        byte[] prefix = Arrays.copyOf(signature, 6);
        if (Arrays.equals(prefix, new byte[] { 0x37, 0x7a, (byte)0xbc, (byte)0xaf, 0x27, 0x1c })) return "7z";
        if (!Arrays.equals(prefix, new byte[] { 0x52, 0x61, 0x72, 0x21, 0x1a, 0x07 })) return null;
        if (signature[6] == 0) return "Rar";
        return signature[6] == 1 && signature[7] == 0 ? "Rar5" : null;
    }

    ArchiveEngine.Package inspect(String code, ArchiveEngine.Cancellation cancel) throws IOException {
        ArchiveEngine.Package archive = new ArchiveEngine.Package();
        archive.nativeFormat = "7z".equals(type) ? "7z" : "RAR";
        archive.end = length;
        if (volumes > 1) archive.nativeFormat = "分卷";
        String[] listing = { "" };
        try {
            run("l", code, cancel, input -> listing[0] = text(input, 16 * 1024 * 1024, false), "-slt");
        } catch (ArchiveEngine.WrongCode wrong) {
            if (code != null && !code.isEmpty()) throw wrong;
            archive.encrypted = true;
            archive.hiddenDirectory = true;
            return archive;
        }
        int marker = listing[0].indexOf("----------\n");
        if (marker < 0) throw new IOException("无法读取压缩包的文件列表。");
        List<String> header = Arrays.asList(listing[0].substring(0, marker).split("\n"));
        if (header.contains("ERRORS:")) throw new IOException("缺卷或分卷损坏。");
        if (volumes > 1) {
            if (!header.contains("Volumes = " + volumes)) throw new IOException("分卷数量不符，请检查缺卷或多余文件。");
            if ("Split".equals(type) && (!header.contains("Type = Split") ||
                    !header.contains("Type = 7z") && !header.contains("Type = zip")))
                throw new IOException("数字分卷仅支持 ZIP、7z。");
            archive.nativeFormat = (header.contains("Type = 7z") ? "7z" : header.contains("Type = zip") ? "ZIP" : "RAR")
                    + " · " + volumes + " 卷";
        } else for (String line : header) {
            if ("Volume = +".equals(line) || "Multivolume = +".equals(line)
                    || (line.startsWith("Volumes = ") && !"Volumes = 1".equals(line)))
                throw new IOException("请在「选择文件」中一次选齐全部分卷。");
        }
        Set<String> names = new HashSet<>();
        for (String record : listing[0].substring(marker + 11).split("\n\n")) {
            cancel.check();
            if (record.isEmpty()) continue;
            Map<String, String> fields = new HashMap<>();
            for (String line : record.split("\n")) {
                int separator = line.indexOf(" = ");
                if (separator <= 0 || fields.put(line.substring(0, separator), line.substring(separator + 3)) != null)
                    throw new IOException("压缩包包含无法安全读取的文件名或条目。");
            }
            ArchiveEngine.Entry entry = new ArchiveEngine.Entry();
            entry.name = fields.get("Path");
            String size = field(fields, "Size");
            if (entry.name == null || entry.name.isEmpty() || entry.name.chars().anyMatch(Character::isISOControl)
                    || !size.matches("[0-9]+")) throw new IOException("压缩包中有无效的文件名或文件大小。");
            try { entry.size = Long.parseLong(size); }
            catch (NumberFormatException invalid) { throw new IOException("压缩包中的文件过大。", invalid); }
            String attributes = field(fields, "Attributes");
            entry.directory = "+".equals(field(fields, "Folder")) || attributes.startsWith("D");
            entry.link = !field(fields, "Symbolic Link").isEmpty() || !field(fields, "Hard Link").isEmpty()
                    || !field(fields, "Copy Link").isEmpty()
                    || Arrays.stream(attributes.split(" ")).anyMatch(value -> value.length() == 10 && value.charAt(0) == 'l');
            if ("+".equals(field(fields, "Encrypted"))) entry.flags = 1;
            String relative = ArchiveEngine.safeName(entry);
            if (!names.add(relative.toLowerCase(Locale.ROOT))) throw new IOException("压缩包内有重名文件。");
            archive.unsupported |= entry.link || "+".equals(field(fields, "Anti")) || "+".equals(field(fields, "Alternate Stream"))
                    || "+".equals(field(fields, "Split Before")) || "+".equals(field(fields, "Split After"));
            archive.encrypted |= entry.encrypted();
            archive.total = Math.addExact(archive.total, entry.size);
            archive.items.add(entry);
        }
        return archive;
    }

    void create7z(ArchiveEngine.Cancellation cancel) throws IOException {
        if(source.exists())throw new IOException("输出已存在。");
        run("a","",cancel,stream->text(stream,4096,true),"-mx=3","-mmt=2","-spd","-bso0");
        verify("",cancel);
    }

    void verify(String code, ArchiveEngine.Cancellation cancel) throws IOException {
        run("t", code, cancel, stream -> text(stream, 4096, true), "-bso0");
    }

    void extract(ArchiveEngine.Package archive, String code, ArchiveEngine.OutputTree target,
            ArchiveEngine.Progress progress, ArchiveEngine.Cancellation cancel) throws IOException {
        if (archive.unsupported) throw new IOException("包内包含暂不支持的条目或链接。");
        if (archive.encrypted && (code == null || code.isEmpty())) throw new IOException("请输入解压码。");
        byte[] buffer = new byte[ArchiveEngine.BLOCK];
        long[] done = { 0 };
        for (ArchiveEngine.Entry item : archive.items) {
            cancel.check();
            String relative = ArchiveEngine.safeName(item);
            if (item.directory) {
                target.directory(relative);
                continue;
            }
            try (OutputStream output = target.file(relative)) {
                long[] written = { 0 };
                run("x", code, cancel, stream -> {
                    for (int count; (count = stream.read(buffer)) >= 0; ) {
                        cancel.check();
                        if (count > item.size - written[0]) throw new IOException("解压数据超出登记大小：" + item.name);
                        output.write(buffer, 0, count);
                        written[0] += count;
                        done[0] += count;
                        cancel.bytes(done[0], archive.total);
                        if (archive.total != 0) progress.update(Math.min(99, (int)(done[0] / (double)archive.total * 100)));
                    }
                }, "-so", "-bso0", "-spd", "-ssc", "-i!" + item.name);
                if (written[0] != item.size) throw new IOException("解压数据长度不符：" + item.name);
            }
        }
    }

    private static String field(Map<String, String> fields, String name) {
        String value = fields.get(name);
        return value == null ? "" : value;
    }

    private interface ReadStream { void read(InputStream stream) throws IOException; }

    private void run(String command, String code, ArchiveEngine.Cancellation cancel, ReadStream reader,
            String... switches) throws IOException {
        cancel.check();
        if (!engine.isFile()) throw new IOException("软件缺少内置的 RAR、7z 解压组件。");
        List<String> args = new ArrayList<>(Arrays.asList(engine.getAbsolutePath(), command, "-t" + type, "-sccUTF-8",
                "-bsp0", "-y"));
        if ("Split".equals(type)) args.remove("-tSplit");
        Collections.addAll(args, switches);
        args.add("--");
        args.add(source.getAbsolutePath());
        boolean pack="a".equals(command);
        if(pack)args.add(".");
        ProcessBuilder builder = new ProcessBuilder(args);
        builder.directory(pack ? new File(source.getParentFile(),"input") : source.getParentFile());
        builder.environment().put("LD_LIBRARY_PATH", engine.getParent());
        builder.environment().put("LC_ALL", "C.UTF-8");
        if (code != null && !code.isEmpty()) ArchiveEngine.checkCode(code);
        Process process = builder.start();
        FutureTask<String> errors = new FutureTask<>(() -> text(process.getErrorStream(), 16384, true));
        Thread drain = new Thread(errors, "directunzip-archive-errors");
        drain.setDaemon(true);
        drain.start();
        Thread watcher = new Thread(() -> {
            try {
                while (process.isAlive()) {
                    cancel.check();
                    Thread.sleep(100);
                }
            } catch (IOException stopped) { process.destroyForcibly(); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        }, "directunzip-archive-cancel");
        watcher.setDaemon(true);
        watcher.start();
        try {
            byte[] line = ((code == null ? "" : code) + "\n").getBytes(StandardCharsets.UTF_8);
            try (OutputStream pipe = process.getOutputStream()) {
                pipe.write(line);
            } catch (IOException ignored) {
                // A plaintext archive may exit before consuming stdin. Check its exit status below.
            } finally { Arrays.fill(line, (byte)0); }
            try (InputStream output = process.getInputStream()) { reader.read(output); }
            int status = process.waitFor();
            String message = errors.get();
            cancel.check();
            if (status == 0) return;
            if (message.toLowerCase(Locale.ROOT).contains("wrong password")) throw new ArchiveEngine.WrongCode();
            if (volumes > 1) throw new IOException("无法读取分卷，请检查是否缺卷、损坏或编号不连续。");
            throw new IOException("无法读取所选 " + ("7z".equals(type) ? "7z" : "RAR") + " 压缩包或其中的文件。");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("操作已取消。");
        } catch (ExecutionException failure) {
            throw new IOException("无法读取解压组件的响应。", failure.getCause());
        } catch (IOException error) {
            cancel.check();
            throw error;
        } finally {
            watcher.interrupt();
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static String text(InputStream input, int limit, boolean truncate) throws IOException {
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) >= 0; ) {
                int keep = Math.min(count, limit - output.size());
                if (keep != count && !truncate) throw new IOException("压缩包目录信息过大。");
                output.write(buffer, 0, keep);
            }
            byte[] bytes = output.toByteArray();
            return ArchiveEngine.utf8(bytes, 0, bytes.length).replace("\r\n", "\n");
        }
    }
}
