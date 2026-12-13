package com.webvideoplayer.player.utils;

/**
 * Lets another thread stop a preview that is being encoded.
 *
 * <p>Cancelling or timing out destroys the running ffmpeg process, which
 * unblocks the thread reading its output.</p>
 */
public final class PreviewCancellation {

    private volatile boolean cancelled;
    private volatile boolean timedOut;
    private volatile Process process;

    public void cancel() {
        cancelled = true;
        kill();
    }

    void timeOut() {
        timedOut = true;
        kill();
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public boolean isTimedOut() {
        return timedOut;
    }

    void attach(Process running) {
        this.process = running;

        if (cancelled || timedOut) {
            kill();
        }
    }

    void detach() {
        this.process = null;
    }

    private void kill() {
        Process running = process;

        if (running != null) {
            running.destroyForcibly();
        }
    }
}
