/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.solarsystem;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.Semaphore;

/**
 * Lets one request at a time reach JPL's Solar System Dynamics services from this process.
 * <p>
 * JPL's Fair Use Policy: "You agree to submit only one API request at a time (no simultaneous requests)." The
 * known-object fetch, Identify all and the report's lookup proxy can run at the same time; each JPL request passes
 * through this gate, in the order the requests arrive. Separate SpacePixels processes (a window and a command-line
 * run) are not covered. Other services, such as IMCCE SkyBoT, do not pass through it.
 */
public final class JplRequestGate {

    /** A request sent while the gate is held. */
    @FunctionalInterface
    public interface Request<T> {
        T send() throws IOException, InterruptedException;
    }

    private static final Semaphore GATE = new Semaphore(1, true);

    private JplRequestGate() {
    }

    /** Whether {@code uri} is a JPL Solar System Dynamics service (SB-Ident, Horizons, SBDB). */
    public static boolean isJpl(URI uri) {
        String host = uri == null || uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return host.equals("ssd-api.jpl.nasa.gov") || host.equals("ssd.jpl.nasa.gov");
    }

    /**
     * Sends {@code request} once no other JPL request of this process is in flight. Waiting can be interrupted;
     * the gate is released when the request ends, also when it fails.
     */
    public static <T> T send(Request<T> request) throws IOException, InterruptedException {
        GATE.acquire();
        try {
            return request.send();
        } finally {
            GATE.release();
        }
    }

    /** Sends {@code request} through the gate when {@code uri} is a JPL service, directly otherwise. */
    public static <T> T send(URI uri, Request<T> request) throws IOException, InterruptedException {
        return isJpl(uri) ? send(request) : request.send();
    }
}
