package eu.startales.spacepixels.solarsystem;

import org.junit.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JPL's Fair Use Policy: one request at a time from this process; other services are not held back. */
public class JplRequestGateTest {

    @Test
    public void jplRequestsFromManyThreadsNeverOverlap() throws Exception {
        assertEquals(1, highestOverlap(URI.create("https://ssd-api.jpl.nasa.gov/sb_ident.api?x=1"), 6));
        assertEquals(1, highestOverlap(URI.create("https://ssd.jpl.nasa.gov/api/horizons.api?x=1"), 6));
    }

    @Test
    public void otherServicesAreNotGated() throws Exception {
        assertTrue(highestOverlap(URI.create("https://ssp.imcce.fr/webservices/skybot/api/conesearch.php"), 4) > 1);
    }

    @Test
    public void recognisesJplHosts() {
        assertTrue(JplRequestGate.isJpl(URI.create("https://SSD-API.jpl.nasa.gov/sb_ident.api")));
        assertTrue(JplRequestGate.isJpl(URI.create("https://ssd.jpl.nasa.gov/api/horizons.api")));
        assertFalse(JplRequestGate.isJpl(URI.create("https://ssp.imcce.fr/webservices/skybot/api/conesearch.php")));
        assertFalse(JplRequestGate.isJpl(URI.create("https://jpl.nasa.gov.example.org/")));
        assertFalse(JplRequestGate.isJpl(null));
    }

    @Test
    public void aFailedRequestReleasesTheGate() throws Exception {
        try {
            JplRequestGate.send(() -> {
                throw new java.io.IOException("JPL answered HTTP 500.");
            });
        } catch (java.io.IOException expected) {
            // the gate must be free again
        }
        assertEquals("free", JplRequestGate.send(() -> "free"));
    }

    /** The most requests in flight at once when {@code threads} threads each send three requests to {@code uri}. */
    private static int highestOverlap(URI uri, int threads) throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger highest = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                done.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < 3; i++) {
                        JplRequestGate.send(uri, () -> {
                            highest.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                            Thread.sleep(15);
                            inFlight.decrementAndGet();
                            return null;
                        });
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : done) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        return highest.get();
    }
}
