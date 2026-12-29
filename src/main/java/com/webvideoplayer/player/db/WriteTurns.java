package com.webvideoplayer.player.db;

import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * SQLite takes one writer, and a transaction that has read cannot wait for another to finish
 * writing: it fails. The writes that happen side by side take turns here instead.
 */
@Component
public class WriteTurns {

    private final ReentrantLock turns = new ReentrantLock(true);

    /** Waits a few seconds for a turn; false means go ahead without one. */
    public boolean tryTake() {
        try {
            return turns.tryLock(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void take() {
        turns.lock();
    }

    /** Runs one short write when its turn comes. */
    public void inTurn(Runnable write) {
        turns.lock();
        try {
            write.run();
        } finally {
            turns.unlock();
        }
    }

    public void release() {
        turns.unlock();
    }
}
