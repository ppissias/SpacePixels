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
import java.time.Duration;

/**
 * A service answered with an HTTP error status. The message reads "&lt;service&gt; answered HTTP &lt;status&gt;...",
 * as the other fetch errors do; {@link #retryAfter} is the wait the service asked for, if it sent one.
 */
public final class HttpAnswerException extends IOException {

    private final int status;
    private final Duration retryAfter;

    public HttpAnswerException(String message, int status, Duration retryAfter) {
        super(message);
        this.status = status;
        this.retryAfter = retryAfter;
    }

    public int status() {
        return status;
    }

    /** The wait from the answer's {@code Retry-After} header, or null when it sent none in seconds. */
    public Duration retryAfter() {
        return retryAfter;
    }

    /** Whether the status means a temporary failure worth asking again after a wait (429 or 5xx). */
    public boolean temporary() {
        return status == 429 || status >= 500 && status <= 599;
    }

    /** Parses a {@code Retry-After} header given in seconds; an HTTP date, a negative or a malformed value gives null. */
    public static Duration retryAfterSeconds(String value) {
        if (value == null) {
            return null;
        }
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds < 0 ? null : Duration.ofSeconds(seconds);
        } catch (NumberFormatException notSeconds) {
            return null;
        }
    }
}
