package cn.directunzip.mobile;

import java.util.*;

// Only queued items may move. The worker takes ownership atomically when it polls.
final class TaskQueue<T> {
    private final List<T> pending = new ArrayList<>();
    synchronized void append(T value) { if (!pending.contains(value)) pending.add(value); }
    synchronized T take() { return pending.isEmpty() ? null : pending.remove(0); }
    synchronized void move(T value, int step) {
        int i = pending.indexOf(value);
        if (i >= 0 && i+step >= 0 && i+step < pending.size()) Collections.swap(pending,i,i+step);
    }
    synchronized boolean remove(T value) { return pending.remove(value); }
    synchronized void clear() { pending.clear(); }
    synchronized int size() { return pending.size(); }
    synchronized List<T> snapshot() { return new ArrayList<>(pending); }
}
