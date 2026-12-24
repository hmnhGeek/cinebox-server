package com.webvideoplayer.player.backup;

import com.webvideoplayer.player.CineBoxApplication;
import com.webvideoplayer.player.lan.LanMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stops the server and starts it again in the same process, so a prepared restore can be applied
 * without the person quitting CineBox. Works the same for the installed app and a source run.
 */
@Component
public class Restarter {

    private static final Logger log = LoggerFactory.getLogger(Restarter.class);

    private final ConfigurableApplicationContext context;
    private final ApplicationArguments arguments;
    private final LanMode lan;
    private final AtomicBoolean restarting = new AtomicBoolean();

    public Restarter(ConfigurableApplicationContext context, ApplicationArguments arguments, LanMode lan) {
        this.context = context;
        this.arguments = arguments;
        this.lan = lan;
    }

    /** Returns at once; the restart follows, after the answer to this request has been sent. */
    public void restart() {
        if (!restarting.compareAndSet(false, true)) {
            return;
        }
        String[] args = arguments.getSourceArgs();
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(750);
                lan.turnOff();
                context.close();
                CineBoxApplication.main(args);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (Throwable failure) {
                // Without a server there is nothing to show; opening CineBox again starts clean.
                log.error("CineBox could not restart. Open it again.", failure);
                System.exit(1);
            }
        }, "cinebox-restart");
        thread.setDaemon(false);
        thread.start();
    }
}
