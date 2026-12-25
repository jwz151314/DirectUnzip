package cn.directunzip.mobile;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.Collections;
import java.util.Locale;

final class FilePreview implements ArchiveEngine.OutputTree {
    final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    final boolean image;
    final String path;

    FilePreview(ArchiveEngine.Package archive, String name, String password) throws IOException {
        if (archive.unsupported || archive.hiddenDirectory) throw new IOException("无法安全识别所选文件。");
        ArchiveEngine.select(archive, Collections.singleton(name));
        ArchiveEngine.Entry item = archive.items.get(0);
        path = ArchiveEngine.safeName(item);
        if (item.encrypted() && password.isEmpty()) throw new IOException("请先在主界面填写解压码。");
        image = picture(name);
        if (item.directory || !supported(name)) throw new IOException("请选择文本或图片。");
        if (item.size < 0 || item.size > ((image ? 8L : 1L) << 20))
            throw new IOException("预览上限为文本 1 MiB、图片 8 MiB。");
    }

    static boolean picture(String name) {
        return name.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|webp)");
    }

    static boolean supported(String name) {
        return picture(name) || name.toLowerCase(Locale.ROOT).matches(".*\\.(txt|md|log|ini|csv|json)");
    }

    public void directory(String name) throws IOException { throw new IOException("目录无法预览。"); }
    public OutputStream file(String name) throws IOException {
        if (!path.equals(name)) throw new IOException("所选文件已变化。");
        return bytes;
    }

    String text() throws IOException {
        byte[] data = bytes.toByteArray();
        String value;
        if (data.length >= 2 && (data[0] == -1 && data[1] == -2 || data[0] == -2 && data[1] == -1))
            value = new String(data, StandardCharsets.UTF_16);
        else try { value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString(); }
        catch (CharacterCodingException e) { value = new String(data, Charset.forName("GBK")); }
        if (value.indexOf('\0') >= 0) throw new IOException("文件不是可预览的文本。");
        return value.startsWith("\ufeff") ? value.substring(1) : value;
    }
}
