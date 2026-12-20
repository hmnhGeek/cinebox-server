package com.webvideoplayer.player.lan;

import org.apache.catalina.LifecycleException;
import org.apache.catalina.LifecycleState;
import org.apache.catalina.connector.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Opens CineBox to other devices on the network, and closes it again. The server itself only ever
 * listens on this computer; LAN mode adds a second listener on this computer's network address.
 * It is always off at start-up and is never remembered.
 *
 * <p>There is deliberately no web endpoint for this class: LAN mode and its code belong to whoever
 * is sitting at the computer, not to a page open in its browser.
 */
@Component
public class LanMode {

    private static final Logger log = LoggerFactory.getLogger(LanMode.class);

    /** While on, {@code url} is null if the network is gone. While off, {@code url} and {@code code} are null. */
    public record Status(boolean on, String url, DeviceAccess.Code code,
                         List<DeviceAccess.DeviceInfo> devices) {
    }

    private final DeviceAccess access;
    private TomcatWebServer server;
    private Connector connector;
    private InetAddress address;

    public LanMode(DeviceAccess access) {
        this.access = access;
    }

    @EventListener
    public synchronized void serverStarted(ServletWebServerInitializedEvent event) {
        if (event.getWebServer() instanceof TomcatWebServer tomcat) {
            server = tomcat;
        }
    }

    /** @throws IllegalStateException with a message for the user when it cannot be turned on */
    public synchronized Status turnOn() {
        if (!access.isOpen()) {
            InetAddress found = findAddress();
            if (found == null) {
                throw new IllegalStateException(
                        "This computer is not connected to a home network. Connect to Wi-Fi or Ethernet and try again.");
            }
            listenOn(found);
            access.open();
            log.info("LAN mode on at {}", url());
        }
        return status();
    }

    public synchronized void turnOff() {
        if (access.isOpen()) {
            access.close();
            stopListening();
            log.info("LAN mode off");
        }
    }

    public synchronized Status status() {
        return new Status(access.isOpen(), url(), access.currentCode(), access.devices());
    }

    /** The device goes back to the code page; the others are not affected. */
    public void disconnect(long deviceId) {
        access.disconnect(deviceId);
    }

    /** Every device goes back to the code page, and LAN mode stays on. */
    public void disconnectAll() {
        access.disconnectAll();
    }

    /** Follows this computer when the router gives it a new address. */
    @Scheduled(fixedDelay = 10_000)
    public synchronized void followAddress() {
        if (!access.isOpen() || address != null && isOurs(address)) {
            return;
        }
        stopListening();
        InetAddress found = findAddress();
        if (found != null) {
            try {
                listenOn(found);
                log.info("LAN mode moved to {}", url());
            } catch (IllegalStateException ex) {
                log.warn("LAN mode could not move to the new address: {}", ex.getMessage());
            }
        }
    }

    private String url() {
        return address == null ? null : "http://" + address.getHostAddress() + ":" + server.getPort();
    }

    private void listenOn(InetAddress target) {
        if (server == null) {
            throw new IllegalStateException("CineBox is still starting. Try again in a moment.");
        }
        Connector added = new Connector();
        added.setPort(server.getPort());
        added.setProperty("address", target.getHostAddress());
        try {
            server.getTomcat().getService().addConnector(added);
        } catch (IllegalArgumentException ex) {
            log.warn("LAN mode could not listen on {}", target.getHostAddress(), ex);
        }
        // Tomcat may only log a failed start, so the state decides.
        if (added.getState() != LifecycleState.STARTED) {
            remove(added);
            throw new IllegalStateException("Port " + server.getPort()
                    + " is already used by another program on this computer's network address.");
        }
        connector = added;
        address = target;
    }

    private void stopListening() {
        if (connector != null) {
            remove(connector);
        }
        connector = null;
        address = null;
    }

    private void remove(Connector old) {
        server.getTomcat().getService().removeConnector(old);
        try {
            old.destroy();
        } catch (LifecycleException ex) {
            log.warn("The network listener did not close cleanly", ex);
        }
    }

    private static boolean isOurs(InetAddress candidate) {
        try {
            return NetworkInterface.getByInetAddress(candidate) != null;
        } catch (SocketException ex) {
            return false;
        }
    }

    /** This computer's home-network IPv4 address (Wi-Fi or Ethernet), or null. */
    static InetAddress findAddress() {
        InetAddress best = null;
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String name = (nic.getDisplayName() + " " + nic.getName()).toLowerCase(Locale.ROOT);
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()
                        || Stream.of("vethernet", "virtualbox", "vmware", "hyper-v", "wsl", "docker", "vpn", "tap")
                                .anyMatch(name::contains)) {
                    continue;
                }
                for (InetAddress found : Collections.list(nic.getInetAddresses())) {
                    if (found instanceof Inet4Address && found.isSiteLocalAddress()) {
                        if (found.getHostAddress().startsWith("192.168.")) {
                            return found;
                        }
                        best = best == null ? found : best;
                    }
                }
            }
        } catch (SocketException ex) {
            log.warn("Could not read this computer's network addresses", ex);
        }
        return best;
    }
}
