package com.webvideoplayer.player.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/** Slows down password guessing. Kept in memory: restarting CineBox needs the computer itself. */
@Component
public class LoginThrottle {

    static final Duration WINDOW = Duration.ofMinutes(10);
    static final int MAX_PER_NAME_AND_ADDRESS = 5;
    static final int MAX_PER_ADDRESS = 20;

    private record Failure(String username, String address, Instant at) {
    }

    private final Clock clock;
    private final Deque<Failure> failures = new ArrayDeque<>();

    @Autowired
    public LoginThrottle() {
        this(Clock.systemUTC());
    }

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    /**
     * Whether another password may be tried now. The try is counted here, before the password is
     * looked at, so tries sent together cannot all get through; {@link #succeeded} takes it back.
     */
    public synchronized boolean tryNow(String username, String address) {
        forgetOld();
        if (isBlocked(username, address)) {
            return false;
        }
        failures.add(new Failure(username, address, clock.instant()));
        return true;
    }

    private boolean isBlocked(String username, String address) {
        long fromAddress = failures.stream().filter(f -> f.address().equals(address)).count();
        long forName = failures.stream()
                .filter(f -> f.address().equals(address) && f.username().equals(username)).count();
        return forName >= MAX_PER_NAME_AND_ADDRESS || fromAddress >= MAX_PER_ADDRESS;
    }

    public synchronized void succeeded(String username, String address) {
        failures.removeIf(f -> f.address().equals(address) && f.username().equals(username));
    }

    private void forgetOld() {
        Instant cutoff = clock.instant().minus(WINDOW);
        failures.removeIf(f -> !f.at().isAfter(cutoff));
    }
}
