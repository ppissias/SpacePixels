/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.util;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * How SpacePixels identifies itself to online services, and the HTTP client it shares between them.
 * <p>
 * JPL's Solar System Dynamics Fair Use Policy asks automated clients for "a valid, application-specific User-Agent
 * request header that includes correct product name, version, and contact information". Every SpacePixels request
 * sends {@link #userAgent()}: the product and version in HTTP's {@code product/version} form, and the project's
 * public repository as the contact, in the comment. No personal address is sent.
 */
public final class HttpIdentity {

    /** The public page through which the project can be contacted. */
    public static final String CONTACT_URL = "https://github.com/ppissias/SpacePixels";
    /** How long a connection may take to open, for the shared client. */
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(20);

    private static final String USER_AGENT = userAgentFor(BuildInfo.version("spacepixels"));
    private static final HttpClient SHARED = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private HttpIdentity() {
    }

    /** The User-Agent of every SpacePixels request, for example {@code SpacePixels/2026.12-01 (+https://...)}. */
    public static String userAgent() {
        return USER_AGENT;
    }

    /** The User-Agent for {@code version}; a version with spaces or slashes is made a single HTTP token. */
    static String userAgentFor(String version) {
        String token = version == null || version.isBlank() ? "development" : version.trim().replaceAll("[\\s/()]+", "-");
        return "SpacePixels/" + token + " (+" + CONTACT_URL + ")";
    }

    /**
     * The HTTP client shared by requests without their own session state (cookies), so connections are reused.
     * It follows ordinary redirects and opens connections within {@link #CONNECT_TIMEOUT}; each request sets its
     * own answer timeout.
     */
    public static HttpClient sharedClient() {
        return SHARED;
    }
}
