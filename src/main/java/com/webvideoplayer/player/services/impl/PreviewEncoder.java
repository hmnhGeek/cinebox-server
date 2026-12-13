package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.utils.PreviewCancellation;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * Creates the preview for one movie. A separate type so the job logic can
 * be tested without running ffmpeg.
 */
public interface PreviewEncoder {

    void encode(
            PreviewTargetService.Target target,
            PreviewCancellation cancellation,
            IntConsumer progress
    ) throws IOException, InterruptedException;
}
