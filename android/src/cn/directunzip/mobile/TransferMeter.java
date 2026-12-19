package cn.directunzip.mobile;

import java.util.Locale;

// A checkpoint is exported one file at a time. Its rate and byte offset are
// independent of the archive-wide counters used for extraction.
final class TransferMeter {
    private long lastTime = -1, lastDone;
    private double speed;
    private boolean writing;
    private int percent;

    void reset() { lastTime = -1; }
    int percent() { return percent; }

    String update(String operation, boolean finalWrite, long done, long total, long now) {
        if (total <= 0) return null;
        boolean start = lastTime < 0 || writing != finalWrite || done < lastDone || done == 0;
        if (start) {
            writing = finalWrite;
            lastTime = now;
            lastDone = done;
            speed = 0;
        }
        int next = Math.min(99, (int)(done * 100.0 / total));
        if (!start && done < total && now - lastTime < 250 && next - percent < 10) return null;
        percent = next;
        if (now - lastTime >= 250 && done > lastDone) {
            double current = (done - lastDone) * 1000.0 / (now - lastTime);
            speed = speed == 0 ? current : speed * 0.7 + current * 0.3;
            lastTime = now;
            lastDone = done;
        }
        String text = (writing ? "最终写入" : operation) + " " + percent + "%";
        if (done == total) return text + (writing ? "  正在保存文件…" : "  正在校验…");
        if (speed > 0) text += "  " + formatSize((long)speed) + "/秒 · 约剩 "
                + (long)Math.ceil((total - done) / speed) + " 秒";
        return text;
    }

    static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double size = bytes;
        for (String unit : new String[] { "KiB", "MiB", "GiB", "TiB" }) {
            size /= 1024;
            if (size < 1024 || "TiB".equals(unit)) return String.format(Locale.ROOT, "%.2f %s", size, unit);
        }
        return bytes + " B";
    }
}
