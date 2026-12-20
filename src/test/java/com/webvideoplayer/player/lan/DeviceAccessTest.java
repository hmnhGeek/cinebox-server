package com.webvideoplayer.player.lan;

import com.webvideoplayer.player.lan.DeviceAccess.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeviceAccessTest {

    private static final String PHONE = "192.168.1.20";
    private static final String TABLET = "192.168.1.21";

    private final MovableClock clock = new MovableClock();
    private final DeviceAccess access = new DeviceAccess(clock);

    @BeforeEach
    void turnOn() {
        access.open();
    }

    private String wrong() {
        return access.currentCode().digits().equals("000000") ? "000001" : "000000";
    }

    private boolean verified(String token) {
        return access.find(token, PHONE) != null;
    }

    private String right() {
        return access.currentCode().digits();
    }

    @Test
    void theRightCodeVerifiesADeviceAndIsThenReplaced() {
        var code = access.currentCode();
        assertTrue(code.digits().matches("\\d{6}"));

        var result = access.verify(code.digits(), PHONE, null);
        assertEquals(Outcome.VERIFIED, result.outcome());
        assertTrue(verified(result.token()));
        assertEquals(1, access.devices().size());
        assertNotSame(code, access.currentCode());
    }

    @Test
    void nothingElseIsAccepted() {
        assertEquals(Outcome.WRONG_CODE, access.verify(wrong(), PHONE, null).outcome());
        assertEquals(Outcome.WRONG_CODE, access.verify(null, PHONE, null).outcome());
        assertFalse(verified(null));
        assertFalse(verified("made-up"));
    }

    @Test
    void codesAndDevicesExpire() {
        var code = access.currentCode();
        assertSame(code, access.currentCode());
        String token = access.verify(code.digits(), PHONE, null).token();

        var next = access.currentCode();
        clock.advance(DeviceAccess.CODE_LIFETIME);
        assertNotSame(next, access.currentCode());

        assertTrue(verified(token));
        clock.advance(DeviceAccess.DEVICE_LIFETIME);
        assertFalse(verified(token));
        assertEquals(0, access.devices().size());
    }

    @Test
    void guessingIsStoppedPerAddressEvenWithTheRightCode() {
        for (int i = 0; i < DeviceAccess.MAX_FAILURES_PER_ADDRESS; i++) {
            assertEquals(Outcome.WRONG_CODE, access.verify(wrong(), PHONE, null).outcome());
        }
        assertEquals(Outcome.TOO_MANY_ATTEMPTS, access.verify(right(), PHONE, null).outcome());
        assertEquals(Outcome.VERIFIED, access.verify(right(), TABLET, null).outcome());

        clock.advance(DeviceAccess.FAILURE_WINDOW);
        assertEquals(Outcome.VERIFIED, access.verify(right(), PHONE, null).outcome());
    }

    @Test
    void guessingFromManyAddressesIsStoppedToo() {
        for (int i = 0; i < DeviceAccess.MAX_FAILURES; i++) {
            access.verify(wrong(), "192.168.1." + i, null);
        }
        assertEquals(Outcome.TOO_MANY_ATTEMPTS, access.verify(right(), "192.168.2.1", null).outcome());
    }

    @Test
    void turningOffForgetsEveryDevice() {
        String token = access.verify(right(), PHONE, null).token();
        access.close();
        assertFalse(verified(token));
        assertNull(access.currentCode());
        access.open();
        assertFalse(verified(token));
    }

    @Test
    void oneDeviceCanBeDisconnectedWithoutTheOthers() {
        String phone = access.verify(right(), PHONE, null).token();
        String tablet = access.verify(right(), TABLET, null).token();
        var streaming = access.find(phone, PHONE);
        assertTrue(streaming.stillConnected());

        access.disconnect(access.devices().getFirst().id());
        assertFalse(streaming.stillConnected());
        assertFalse(verified(phone));
        assertTrue(verified(tablet));
        assertEquals(1, access.devices().size());

        access.disconnectAll();
        assertFalse(verified(tablet));
        assertTrue(access.isOpen());
        assertEquals(Outcome.VERIFIED, access.verify(right(), PHONE, null).outcome());
    }

    @Test
    void devicesAreListedWithANameAndWhenTheyWereLastActive() {
        String token = access.verify(right(), PHONE, "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36").token();
        var before = access.devices().getFirst();
        assertEquals("Android phone, Chrome", before.name());
        assertEquals(PHONE, before.address());

        clock.advance(Duration.ofMinutes(3));
        assertEquals(before, access.devices().getFirst());
        access.find(token, TABLET);
        var after = access.devices().getFirst();
        assertEquals(clock.instant(), after.lastActive());
        assertEquals(TABLET, after.address());
    }

    @Test
    void namesNeverRepeatWhatTheDeviceSent() {
        assertEquals("Unknown device", DeviceName.from(null));
        assertEquals("Unknown device", DeviceName.from("<html>Your bank"));
        assertEquals("iPhone, Safari", DeviceName.from("Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) "
                + "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"));
        assertEquals("Windows PC, Edge", DeviceName.from("Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0"));
        assertEquals("Samsung TV, Samsung Internet", DeviceName.from("Mozilla/5.0 (SMART-TV; LINUX; Tizen 7.0) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/5.0 Chrome/94.0 TV Safari/537.36"));
    }

    private static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
