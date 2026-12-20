package com.webvideoplayer.player.lan;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Decides which other devices may use CineBox while LAN mode is on. A device proves that its user
 * can see this computer by entering the random code shown here, and then holds a random token.
 *
 * <p>Everything is in memory on purpose: turning LAN mode off, or quitting, forgets every device.
 */
@Component
public class DeviceAccess {

    public static final Duration CODE_LIFETIME = Duration.ofMinutes(5);
    public static final Duration DEVICE_LIFETIME = Duration.ofDays(7);
    static final Duration FAILURE_WINDOW = Duration.ofMinutes(10);
    static final int MAX_FAILURES_PER_ADDRESS = 5;
    /** Across all addresses, because one machine on a network can use many of them. */
    static final int MAX_FAILURES = 50;

    public enum Outcome { VERIFIED, WRONG_CODE, TOO_MANY_ATTEMPTS }

    /** {@code token} is null unless the device was verified. */
    public record Verification(Outcome outcome, String token) {
    }

    public record Code(String digits, Instant expiresAt) {
    }

    /** What the person at the computer sees of a device. {@code id} is not the device's secret token. */
    public record DeviceInfo(long id, String name, String address, Instant lastActive) {
    }

    private record Failure(String address, Instant at) {
    }

    /** One verified device. Responses in progress keep hold of it, so they can stop when it is disconnected. */
    final class Device {
        private final long id;
        private final String name;
        private final Instant expiresAt;
        private volatile String address;
        private volatile Instant lastActive;
        private volatile boolean connected = true;

        private Device(long id, String name, String address) {
            this.id = id;
            this.name = name;
            this.address = address;
            this.lastActive = clock.instant();
            this.expiresAt = lastActive.plus(DEVICE_LIFETIME);
        }

        /** Records activity. False once the device has been disconnected. */
        boolean stillConnected() {
            if (connected) {
                lastActive = clock.instant();
            }
            return connected;
        }
    }

    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final Map<String, Device> devices = new HashMap<>();
    private final Deque<Failure> failures = new ArrayDeque<>();
    private long nextId = 1;
    private boolean open;
    private Code code;

    @Autowired
    public DeviceAccess() {
        this(Clock.systemUTC());
    }

    DeviceAccess(Clock clock) {
        this.clock = clock;
    }

    synchronized void open() {
        close();
        open = true;
    }

    synchronized void close() {
        open = false;
        code = null;
        disconnectAll();
        failures.clear();
    }

    public synchronized boolean isOpen() {
        return open;
    }

    /** The code to enter now, or null while LAN mode is off. */
    synchronized Code currentCode() {
        if (!open) {
            return null;
        }
        Instant now = clock.instant();
        if (code == null || !now.isBefore(code.expiresAt())) {
            code = new Code(String.format("%06d", random.nextInt(1_000_000)), now.plus(CODE_LIFETIME));
        }
        return code;
    }

    /** Longest connected first, so the order does not change while someone is reading it. */
    synchronized List<DeviceInfo> devices() {
        forgetExpired();
        return devices.values().stream()
                .sorted(Comparator.comparingLong(device -> device.id))
                .map(device -> new DeviceInfo(device.id, device.name, device.address, device.lastActive))
                .toList();
    }

    /** The device needs a new code to return, and anything it is streaming stops. */
    synchronized void disconnect(long id) {
        devices.values().removeIf(device -> {
            if (device.id == id) {
                device.connected = false;
            }
            return device.id == id;
        });
    }

    synchronized void disconnectAll() {
        devices.values().forEach(device -> device.connected = false);
        devices.clear();
    }

    public synchronized Verification verify(String entered, String address, String userAgent) {
        forgetExpired();
        if (failures.size() >= MAX_FAILURES
                || failures.stream().filter(f -> f.address().equals(address)).count() >= MAX_FAILURES_PER_ADDRESS) {
            return new Verification(Outcome.TOO_MANY_ATTEMPTS, null);
        }
        Code expected = currentCode();
        if (expected == null || entered == null || !MessageDigest.isEqual(
                expected.digits().getBytes(StandardCharsets.UTF_8),
                entered.getBytes(StandardCharsets.UTF_8))) {
            failures.add(new Failure(address, clock.instant()));
            return new Verification(Outcome.WRONG_CODE, null);
        }
        code = null;   // a code works once
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = HexFormat.of().formatHex(raw);
        devices.put(token, new Device(nextId++, DeviceName.from(userAgent), address));
        return new Verification(Outcome.VERIFIED, token);
    }

    /** The verified device holding this token, now seen at {@code address}, or null. */
    synchronized Device find(String token, String address) {
        forgetExpired();
        Device device = token == null ? null : devices.get(token);
        if (device != null) {
            device.address = address;
            device.stillConnected();
        }
        return device;
    }

    private void forgetExpired() {
        Instant now = clock.instant();
        devices.values().removeIf(device -> {
            boolean expired = !now.isBefore(device.expiresAt);
            if (expired) {
                device.connected = false;
            }
            return expired;
        });
        failures.removeIf(failure -> !now.isBefore(failure.at().plus(FAILURE_WINDOW)));
    }
}
