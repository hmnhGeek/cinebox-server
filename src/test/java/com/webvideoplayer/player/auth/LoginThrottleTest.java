package com.webvideoplayer.player.auth;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class LoginThrottleTest {

    @Test
    void passwordsTriedAllAtOnceDoNotGetPastTheLimit() throws Exception {
        LoginThrottle throttle = new LoginThrottle();
        int allowed = 0;
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<Future<Boolean>> tries = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                tries.add(pool.submit(() -> throttle.tryNow("boss", "192.168.1.9")));
            }
            for (Future<Boolean> attempt : tries) {
                allowed += attempt.get() ? 1 : 0;
            }
        }
        assertEquals(LoginThrottle.MAX_PER_NAME_AND_ADDRESS, allowed);
        assertTrue(throttle.tryNow("boss", "192.168.1.10"), "another device is not held up");
    }
}
