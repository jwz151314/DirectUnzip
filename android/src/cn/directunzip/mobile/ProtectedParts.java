package cn.directunzip.mobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

// Only the last record can be short. Rewriting that tail always generates a new IV.
final class ProtectedParts implements Closeable {
    private static final int BLOCK = 512 * 1024, IV = 12, EXTRA = IV + 16;
    private final RandomAccessFile file;
    private final SecretKey key;
    private final String id;
    private final byte[] buffer = new byte[BLOCK];
    private long position, length, current = -1;
    private boolean dirty;

    static long logicalLength(long n) throws IOException {
        long tail = n % (BLOCK + EXTRA);
        if (tail != 0 && tail <= EXTRA) throw new IOException("断点文件不完整，请在高级设置中清除断点。");
        return (n / (BLOCK + EXTRA)) * BLOCK + (tail == 0 ? 0 : tail - EXTRA);
    }

    ProtectedParts(File path, SecretKey key) throws IOException {
        this.key = key;
        id = path.getName();
        file = new RandomAccessFile(path, "rw");
        try {
            if (file.getChannel().tryLock() == null) throw new IOException("断点已在使用。");
            length = logicalLength(file.length());
        } catch (IOException | RuntimeException failure) { file.close(); throw failure; }
    }

    long length() { return length; }

    private byte[] aad() { return (id + "/" + current).getBytes(StandardCharsets.UTF_8); }

    private void seal() throws IOException {
        if (!dirty) return;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            cipher.updateAAD(aad());
            if (cipher.getIV().length != IV) throw new IOException("不支持此加密设备的 IV 长度。");
            int size = (int)Math.min(BLOCK, length - current * BLOCK);
            byte[] data = cipher.doFinal(buffer, 0, size);
            file.seek(current * (BLOCK + EXTRA));
            file.write(cipher.getIV());
            file.write(data);
            dirty = false;
        } catch (GeneralSecurityException ex) { throw new IOException("无法保护断点。", ex); }
    }

    private void load() throws IOException {
        long index = position / BLOCK;
        if (current == index) return;
        seal();
        current = index;
        if (index * BLOCK >= length) return;
        try {
            file.seek(current * (BLOCK + EXTRA));
            byte[] iv = new byte[IV];
            file.readFully(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(aad());
            int n = (int)Math.min(BLOCK, length - current * BLOCK);
            byte[] data = new byte[n + 16];
            file.readFully(data);
            byte[] clear = cipher.doFinal(data);
            if (clear.length != n) throw new IOException("断点长度无效。");
            System.arraycopy(clear, 0, buffer, 0, n);
            Arrays.fill(clear, (byte)0);
        } catch (GeneralSecurityException ex) {
            throw new IOException("断点校验失败，请在高级设置中清除断点。", ex);
        }
    }

    void seek(long offset) throws IOException {
        if (offset < 0 || offset > length) throw new EOFException();
        position = offset;
    }

    void readFully(byte[] bytes, int offset, int count) throws IOException {
        if (count > length - position) throw new EOFException();
        while (count > 0) {
            load();
            int start = (int)(position % BLOCK);
            int n = Math.min(count, BLOCK - start);
            System.arraycopy(buffer, start, bytes, offset, n);
            offset += n;
            position += n;
            count -= n;
        }
    }

    void write(byte[] bytes, int offset, int count) throws IOException {
        if (position != length) throw new IOException("只能在已验证的断点后续写。");
        while (count > 0) {
            load();
            int start = (int)(position % BLOCK);
            int n = Math.min(count, BLOCK - start);
            System.arraycopy(bytes, offset, buffer, start, n);
            dirty = true;
            offset += n;
            length = position += n;
            count -= n;
        }
    }

    void sync() throws IOException { seal(); file.getFD().sync(); }
    @Override public void close() throws IOException {
        try { seal(); }
        finally { Arrays.fill(buffer, (byte)0); file.close(); }
    }
}
