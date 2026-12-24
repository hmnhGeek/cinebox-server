package com.webvideoplayer.player.backup;

import java.io.IOException;

/** A problem with a backup or restore, worded for the person doing it. */
public class BackupException extends IOException {

    public BackupException(String message) {
        super(message);
    }
}
