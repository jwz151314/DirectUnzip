package cn.directunzip.mobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

// Rebuild the decoder and MAC by reading the original stream. Compare every byte
// already on disk and append only the missing suffix. No passwords are persisted.
final class ResumeOutput extends OutputStream implements VideoEngine.Checkpoint {
    static final long MIB = 1024L * 1024, MINIMUM = 8 * MIB, RESERVE = 64 * MIB;
    interface Space { void check(long size, long extra) throws IOException; }
    private final OutputStream target;
    private final File part;
    private final ArchiveEngine.Cancellation cancel;
    private final Space space;
    private final byte[] one = new byte[1];
    private byte[] scratch;
    private ProtectedParts saved;
    private long prefix, position, length = -1;
    private boolean invalid;

    ResumeOutput(OutputStream target, File cache, String identity, Space space, ArchiveEngine.Cancellation cancel) {
        this.target = target;
        this.space = space;
        this.cancel = cancel;
        part = cache == null ? null : location(cache, identity);
    }

    static File location(File cache, String identity) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (byte b : bytes) name.append(Integer.toHexString(256 + (b & 255)).substring(1));
            return new File(cache, name + ".du2");
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static void requireSpace(long available, long size) throws IOException {
        if (size < 0 || available - RESERVE < size)
            throw new IOException("空间不足。还需写入 " + (size / MIB + (size % MIB == 0 ? 0 : 1))
                    + " MiB，可用 " + available / MIB + " MiB，另需保留 64 MiB。");
    }

    @Override public void prepare(long size) throws IOException {
        boolean resume = part != null && size >= MINIMUM;
        length = size;
        prefix = resume ? ProtectedParts.logicalLength(part.length()) : 0;
        if (prefix > size) throw mismatch();
        space.check(size, resume ? Math.addExact(size - prefix, ((size - prefix) / (512 * 1024) + 1) * 28) : 0);
        if (!resume) return;
        File parent = part.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法创建断点目录。");
        saved = new ProtectedParts(part, PartKey.open());
        if (saved.length() != prefix) throw mismatch();
        scratch = new byte[ArchiveEngine.BLOCK];
        if (prefix > 0) cancel.resuming(prefix);
    }

    @Override public boolean replaying() { return position < prefix; }

    @Override public void restoreSalt(byte[] salt) throws IOException {
        if (position >= prefix) return;
        saved.readFully(salt, 0, (int)Math.min(prefix - position, salt.length));
        saved.seek(position);
    }

    private IOException mismatch() {
        invalid = true;
        return new IOException("断点校验失败，请核对来源和密码，或在高级设置中清除断点。");
    }

    long reused() { return Math.min(position, prefix); }

    @Override public void write(int b) throws IOException {
        one[0] = (byte)b;
        write(one, 0, 1);
    }

    @Override public void write(byte[] bytes, int offset, int count) throws IOException {
        if (saved == null) { target.write(bytes, offset, count); return; }
        while (count > 0 && position < prefix) {
            int n = (int)Math.min(prefix - position, Math.min(count, scratch.length));
            saved.readFully(scratch, 0, n);
            for (int i = 0; i < n; i++) if (bytes[offset + i] != scratch[i]) throw mismatch();
            position += n;
            offset += n;
            count -= n;
        }
        if (count > length - position) throw mismatch();
        if (count > 0) {
            saved.write(bytes, offset, count);
            position += count;
        }
    }

    @Override public void close() throws IOException {
        boolean copied = false;
        try (OutputStream out = target; ProtectedParts file = saved) {
            if (file == null || invalid || position != length) return;
            cancel.check();
            cancel.writing(0, length);
            file.sync();
            file.seek(0);
            for (long left = length; left > 0; ) {
                cancel.check();
                int n = (int)Math.min(scratch.length, left);
                file.readFully(scratch, 0, n);
                out.write(scratch, 0, n);
                left -= n;
                cancel.writing(length - left, length);
            }
            cancel.check();
            out.flush();
            cancel.check();
            copied = true;
        }
        if (copied) part.delete();
    }
}
