package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.utils.PreviewCancellation;
import com.webvideoplayer.player.utils.VideoDurationUtils;
import com.webvideoplayer.player.utils.VideoPreviewUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.function.IntConsumer;

@Component
public class FfmpegPreviewEncoder implements PreviewEncoder {

    private final int threads;
    private final long timeoutSeconds;

    public FfmpegPreviewEncoder(
            @Value("${cinebox.previews.ffmpeg-threads:2}") int threads,
            @Value("${cinebox.previews.timeout-seconds:900}") long timeoutSeconds
    ) {
        this.threads = Math.max(0, threads);
        this.timeoutSeconds = Math.max(30, timeoutSeconds);
    }

    @Override
    public void encode(
            PreviewTargetService.Target target,
            PreviewCancellation cancellation,
            IntConsumer progress
    ) throws IOException, InterruptedException {

        double duration = VideoDurationUtils.getDuration(target.videoFile());

        if (target.ownPreview() != null) {
            VideoPreviewUtils.generateBeside(target.videoFile(), duration, threads,
                    timeoutSeconds, cancellation, progress);
            return;
        }

        VideoPreviewUtils.generate(
                target.videoFile(),
                target.movieFolder(),
                duration,
                threads,
                timeoutSeconds,
                cancellation,
                progress
        );
    }
}
