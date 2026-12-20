package eu.startales.spacepixels.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Links to the documentation name this version's tags, and the development line when the version is not a release. */
public class ProjectDocsTest {
    @Test public void aReleaseLinksToItsTagsAndADevelopmentBuildToMaster() {
        assertEquals("2026.12-02", ProjectDocs.spacePixelsRef("2026.12-02"));
        assertEquals("spacepixels-2026.12-02", ProjectDocs.jTransientRef("2026.12-02"));
        for (String unknown : new String[]{null, "", "development", "${version}"}) {
            assertEquals("master", ProjectDocs.spacePixelsRef(unknown));
            assertEquals("master", ProjectDocs.jTransientRef(unknown));
        }
        assertTrue(ProjectDocs.spacePixels("CLI.md#context").matches("https://github\\.com/ppissias/SpacePixels/blob/[^/]+/CLI\\.md#context"));
        assertTrue(ProjectDocs.jTransient("ALGORITHM.md").matches("https://github\\.com/ppissias/JTransient/blob/[^/]+/ALGORITHM\\.md"));
    }
}
