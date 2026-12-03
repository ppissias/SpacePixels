package eu.startales.spacepixels.util;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * JPL's Fair Use Policy asks for "a valid, application-specific User-Agent request header that includes correct
 * product name, version, and contact information": SpacePixels sends one, everywhere.
 */
public class HttpIdentityTest {

    @Test
    public void namesTheProductVersionAndContact() {
        assertEquals("SpacePixels/2026.12-01 (+https://github.com/ppissias/SpacePixels)", HttpIdentity.userAgentFor("2026.12-01"));
        assertEquals("SpacePixels/development (+https://github.com/ppissias/SpacePixels)", HttpIdentity.userAgentFor(null));
        assertEquals("SpacePixels/1.0-beta-2 (+https://github.com/ppissias/SpacePixels)", HttpIdentity.userAgentFor("1.0 beta/2"));
        assertTrue(HttpIdentity.userAgent(), HttpIdentity.userAgent().matches("SpacePixels/[^\\s/()]+ \\(\\+https://\\S+\\)"));
    }

    @Test
    public void theClientIsShared() {
        assertSame(HttpIdentity.sharedClient(), HttpIdentity.sharedClient());
    }

    /** No request sets its own User-Agent text: every one uses {@link HttpIdentity#userAgent()}. */
    @Test
    public void everyRequestUsesTheSharedUserAgent() throws IOException {
        Path sources = Path.of("src", "main", "java");
        Pattern header = Pattern.compile("\"User-Agent\"\\s*,\\s*(\\S{1,40})");
        List<String> others = new ArrayList<>();
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher matcher = header.matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (matcher.find()) {
                    if (!matcher.group(1).startsWith("HttpIdentity.userAgent()")) {
                        others.add(file + ": " + matcher.group(1));
                    }
                }
            }
        }
        assertTrue(others.toString(), others.isEmpty());
    }
}
