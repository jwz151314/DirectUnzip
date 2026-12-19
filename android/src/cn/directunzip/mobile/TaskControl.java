package cn.directunzip.mobile;

import java.io.InterruptedIOException;
import java.io.IOException;

class TaskControl implements ArchiveEngine.Cancellation {
    volatile boolean paused, cancelled;
    synchronized void pause(boolean value) {
        if (cancelled) return;
        paused = value;
        notifyAll();
    }
    synchronized void cancel() {
        cancelled = true;
        paused = false;
        notifyAll();
    }
    @Override public void check() throws IOException {
        if (paused) synchronized (this) {
            try { while (paused && !cancelled) wait(); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("操作被中断。");
            }
        }
        if (cancelled) throw new InterruptedIOException("操作已取消。");
    }
}
