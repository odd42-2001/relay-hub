package com.April.relayhub;

/**
 * UI-thread-owned coalescer: at most one running task and one latest desired object.
 * Identity comparisons are intentional: different Snap instances are different requests.
 * An empty successful result is still an attempt, not a reason to enqueue it indefinitely.
 */
public final class LatestOnly<T> {
    private T latest, running, attempted;
    private boolean closed;

    public void offer(T value) { if (!closed) latest = value; }

    public T start() {
        if (closed || running != null || latest == null || latest == attempted) return null;
        running = attempted = latest;
        return running;
    }

    public boolean canPublish(T value) {
        return !closed && value != null && running == value && latest == value;
    }

    public void complete(T value) { if (running == value) running = null; }

    public boolean pending(T value) {
        return !closed && value != null && latest == value
                && (running == value || attempted != value);
    }

    public void close() { closed = true; latest = running = attempted = null; }
}
