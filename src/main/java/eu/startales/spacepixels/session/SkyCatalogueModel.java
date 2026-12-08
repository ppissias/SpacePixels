/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.session;

import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.SkySnapshot;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The sky catalogue of the imported session, its predicted asteroids and comets and its plate-solution correction,
 * shared by the main window (which fetches, fits or loads them) and the frame viewers (which draw the catalogue and
 * the predictions, and switch the correction on or off). The catalogue listeners hear of both the catalogue and the
 * predictions.
 * A viewer that is open when either arrives is told, and offers it without changing what it shows. Used on the Swing
 * thread only.
 */
public final class SkyCatalogueModel {


    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> correctionListeners = new CopyOnWriteArrayList<>();
    private SkyCatalogue catalogue;
    private SolarSystemObjects solarSystem;
    private PlateSolutionCorrection correction;
    private File sessionFolder;
    private BiConsumer<PlateSolutionCorrection, Consumer<Throwable>> correctionWriter;
    private Throwable saveFailure;
    private boolean closed;

    /** The session owner's asynchronous writer; it receives a detached correction and suppresses late completion. */
    void setCorrectionWriter(BiConsumer<PlateSolutionCorrection, Consumer<Throwable>> writer) {
        correctionWriter = writer;
    }
    public Throwable getSaveFailure() { return saveFailure; }
    public boolean isClosed() { return closed; }
    public void close() { closed = true; }


    /** The catalogue of the session, or null. */
    public SkyCatalogue get() {
        return catalogue;
    }

    public void set(SkyCatalogue catalogue) {
        this.catalogue = catalogue;
        for (Runnable listener : listeners) {
            listener.run();
        }
    }

    /** The predicted asteroids and comets of the session, or null. */
    public SolarSystemObjects getSolarSystem() {
        return solarSystem;
    }

    /** Replaces the predictions, never changing them in place, and tells the catalogue listeners. */
    public void setSolarSystem(SolarSystemObjects solarSystem) {
        this.solarSystem = solarSystem;
        for (Runnable listener : listeners) {
            listener.run();
        }
    }

    /** The folder of the session, where the correction is kept. */
    public void setSessionFolder(File folder) {
        this.sessionFolder = folder;
    }

    /** The plate-solution correction fitted for the session, whether in use or not; null when there is none. */
    public PlateSolutionCorrection getCorrection() {
        return correction;
    }

    public boolean isCorrectionEnabled() {
        return correction != null && correction.enabled;
    }

    public void setCorrection(PlateSolutionCorrection correction) {
        this.correction = correction;
        saveFailure = null;
        fireCorrectionChanged();
    }

    /** Switches the correction on or off at once, and saves it like {@link #saveCorrection}. */
    public void setCorrectionEnabled(boolean enabled) throws IOException {
        if (closed) throw new IOException("This session is closed.");
        if (correction == null || !correction.isNeeded()) {
            return;
        }
        PlateSolutionCorrection updated = correction.copy();
        updated.enabled = enabled;
        updated.userEnabled = enabled;
        saveCorrection(updated);
    }

    /**
     * Puts {@code updated} in use at once and saves a copy on the session writer. Passing null invalidates the
     * correction in memory and deletes any saved correction file on disk (used when switching Gaia releases).
     */
    public void saveCorrection(PlateSolutionCorrection updated) throws IOException {
        if (closed) throw new IOException("This session is closed.");
        PlateSolutionCorrection snapshot = updated == null ? null : updated.copy();
        if (correctionWriter == null) {
            if (snapshot == null) {
                PlateSolutionCorrection.delete(sessionFolder);
            } else {
                PlateSolutionCorrection.save(sessionFolder, snapshot);
            }
            setCorrection(updated);
            return;
        }
        correction = updated;
        correctionWriter.accept(snapshot, failure -> {
            saveFailure = failure;
            fireCorrectionChanged();
        });
        fireCorrectionChanged();
    }

    /**
     * The catalogue and the correction as a run takes them when it is admitted. The correction is copied; a
     * catalogue is replaced, never changed, once set, so the run keeps what it was given.
     */
    public SkySnapshot snapshot() {
        return new SkySnapshot(sessionFolder, correction == null ? null : correction.copy(), catalogue, solarSystem);
    }

    private void fireCorrectionChanged() {
        for (Runnable listener : correctionListeners) {
            listener.run();
        }
    }

    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    public void addCorrectionListener(Runnable listener) {
        correctionListeners.add(listener);
    }

    public void removeCorrectionListener(Runnable listener) {
        correctionListeners.remove(listener);
    }

    public int listenerCount() {
        return listeners.size() + correctionListeners.size();
    }
}
