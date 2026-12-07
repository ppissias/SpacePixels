/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.detection;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Binds a run's {@link RunPreviewSink} to its thread, as JTransient's cancellation scope does, so the loading loop and
 * the report writers can offer pictures without passing the sink through every call. Without an open scope, as in
 * headless and API runs, an offer does nothing and no picture is made.
 */
public final class RunPreviewScope implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(RunPreviewScope.class.getName());
    private static final ThreadLocal<RunPreviewSink> CURRENT = new ThreadLocal<>();
    /** Draws pictures of whole frames away from the run's threads, one at a time. */
    private static final ExecutorService BACKGROUND = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "SpacePixels run pictures");
        thread.setDaemon(true);
        return thread;
    });
    /** Whether a background picture is being drawn; offers made meanwhile are dropped. */
    private static final AtomicBoolean DRAWING = new AtomicBoolean();

    private final Thread owner = Thread.currentThread();
    private final RunPreviewSink previous;

    private RunPreviewScope(RunPreviewSink sink) {
        previous = CURRENT.get();
        CURRENT.set(Objects.requireNonNull(sink, "sink"));
    }

    public static RunPreviewScope open(RunPreviewSink sink) {
        return new RunPreviewScope(sink);
    }

    /** This thread's sink, or null when no live view is open. */
    public static RunPreviewSink currentSink() {
        return CURRENT.get();
    }

    /**
     * Opens a nested scope whose pictures carry {@code label} before their captions, for example an iterative pass;
     * returns null, which try-with-resources accepts, when no live view is open.
     */
    public static RunPreviewScope labelled(String label) {
        RunPreviewSink sink = CURRENT.get();
        if (sink == null) {
            return null;
        }
        String prefix = label + " · ";
        return open(new RunPreviewSink() {
            @Override
            public boolean wantsPreview(boolean stageChange) {
                return sink.wantsPreview(stageChange);
            }

            @Override
            public void preview(RunPreview preview) {
                sink.preview(preview.withCaptionPrefix(prefix));
            }
        });
    }

    /**
     * Makes a picture with {@code maker} and hands it over, only when this thread's sink wants one now. A picture that
     * cannot be made is skipped: a preview never fails or delays the run.
     */
    public static void offer(boolean stageChange, Supplier<RunPreview> maker) {
        RunPreviewSink sink = CURRENT.get();
        if (sink == null) {
            return;
        }
        try {
            if (!sink.wantsPreview(stageChange)) return;
            RunPreview preview = maker.get();
            if (preview != null) {
                sink.preview(preview);
            }
        } catch (RuntimeException failure) {
            LOGGER.log(Level.FINE, "Skipped a live-view picture", failure);
        }
    }

    /**
     * As {@link #offer}, for a picture that takes tens of milliseconds to draw, such as a whole frame: the calling thread
     * only asks whether one is wanted, and the picture is drawn on a background thread. While one is being drawn,
     * further offers are dropped. {@code sink} may be null, for none; worker threads pass the sink their run captured.
     */
    public static void offerInBackground(RunPreviewSink sink, Supplier<RunPreview> maker) {
        if (sink == null || !DRAWING.compareAndSet(false, true)) {
            return;
        }
        try {
            if (!sink.wantsPreview(false)) {
                DRAWING.set(false);
                return;
            }
            BACKGROUND.execute(() -> {
                try {
                    RunPreview preview = maker.get();
                    if (preview != null) {
                        sink.preview(preview);
                    }
                } catch (RuntimeException failure) {
                    LOGGER.log(Level.FINE, "Skipped a live-view picture", failure);
                } finally {
                    DRAWING.set(false);
                }
            });
        } catch (RuntimeException failure) {
            DRAWING.set(false);
            LOGGER.log(Level.FINE, "Skipped a live-view picture", failure);
        }
    }

    /** {@link #offerInBackground(RunPreviewSink, Supplier)} with this thread's sink. */
    public static void offerInBackground(Supplier<RunPreview> maker) {
        offerInBackground(CURRENT.get(), maker);
    }

    @Override
    public void close() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("A preview scope must close on its opening thread.");
        }
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }
}
