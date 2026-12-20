package cn.directunzip.mobile;

import java.io.IOException;

final class VideoSpace {
    static final long UNKNOWN = -1;

    static long availableBytes(long blocks, long available, long fragmentSize, long blockSize) {
        long unit = fragmentSize > 0 ? fragmentSize : blockSize;
        if (blocks <= 0 || available < 0 || available > blocks || unit <= 0) return UNKNOWN;
        return available > Long.MAX_VALUE / unit ? Long.MAX_VALUE : available * unit;
    }

    // A provider may expose only a write pipe. Its quota is unknown, not zero.
    static void check(long available, long cacheAvailable, boolean shared, long size, long extra)
            throws IOException {
        if (extra > 0) ResumeOutput.requireSpace(cacheAvailable, extra);
        if (available == UNKNOWN) return;
        if (shared && extra > Long.MAX_VALUE - size) throw new IOException("视频和断点所需空间过大。");
        ResumeOutput.requireSpace(available, shared ? size + extra : size);
    }
}
