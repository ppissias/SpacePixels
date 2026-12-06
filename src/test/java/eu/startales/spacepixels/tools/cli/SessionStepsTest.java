package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.skycatalog.SkyField;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemQuery;
import eu.startales.spacepixels.solarsystem.SolarSystemStore;
import eu.startales.spacepixels.testsupport.SyntheticDatasetFactory;
import eu.startales.spacepixels.tools.cli.SessionSteps.SavedPredictions;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import static org.junit.Assert.assertEquals;

/**
 * Which saved known-object predictions {@code solve} keeps. Frames without a site in their headers are predicted for
 * the workspace's site, so correcting that site must make {@code solve} fetch them again rather than report them as
 * existing.
 */
public class SessionStepsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void predictionsForAnotherObserverFieldSpanOrDepthAreFetchedAgain() throws Exception {
        File root = temporary.newFolder("root");
        File frames = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "night", 3).toFile();
        FitsFileInformation[] files = FitsImportService.readMetadata(frames);
        // No observatory code, so the site is the observer, as for frames without a site in their headers.
        Workspace athens = Workspace.create(root, "", "37.9", "23.7", "120", null, null);
        SolarSystemQuery query = SolarSystemQuery.of(files, athens.config());

        assertEquals(SavedPredictions.NONE, SessionSteps.savedPredictions(null, query));

        // Saved as a fetch for this query writes them, then read back as solve reads them.
        SolarSystemStore.save(frames, fetchedFor(query));
        SolarSystemObjects saved = SolarSystemStore.load(frames);
        assertEquals(SavedPredictions.CURRENT, SessionSteps.savedPredictions(saved, query));

        // The user corrects the workspace's site: the same frames now ask for another observer.
        Workspace sydney = Workspace.create(root, null, "-33.9", "151.2", "50", null, null);
        SolarSystemQuery corrected = SolarSystemQuery.of(files, sydney.config());
        assertEquals(SavedPredictions.ELSEWHERE, SessionSteps.savedPredictions(saved, corrected));

        // Another field, or a span the saved predictions do not cover.
        SolarSystemObjects otherField = fetchedFor(query);
        File elsewhere = SyntheticDatasetFactory.createSolvedMono16FitsSequence(root.toPath(), "elsewhere", 3, 120.0, -30.0).toFile();
        SolarSystemQuery elsewhereQuery = SolarSystemQuery.of(FitsImportService.readMetadata(elsewhere), athens.config());
        otherField.field = SkyField.of(elsewhereQuery.transformer(), elsewhereQuery.width(), elsewhereQuery.height());
        assertEquals(SavedPredictions.ELSEWHERE, SessionSteps.savedPredictions(otherField, query));
        SolarSystemObjects shortSpan = fetchedFor(query);
        shortSpan.startMillis = query.startMillis() - 2 * 3_600_000L;
        shortSpan.endMillis = query.startMillis() - 3_600_000L;
        assertEquals(SavedPredictions.ELSEWHERE, SessionSteps.savedPredictions(shortSpan, query));

        // Shallower than asked, and a failed fetch saved by an earlier version.
        assertEquals(SavedPredictions.SHALLOWER, SessionSteps.savedPredictions(saved, query.withMagnitudeLimit(query.magnitudeLimit() + 1)));
        SolarSystemObjects failed = fetchedFor(query);
        failed.source = "";
        assertEquals(SavedPredictions.FAILED, SessionSteps.savedPredictions(failed, query));
    }

    /** Predictions as a successful fetch for {@code query} saves them. */
    private static SolarSystemObjects fetchedFor(SolarSystemQuery query) {
        SolarSystemObjects objects = new SolarSystemObjects();
        objects.field = SkyField.of(query.transformer(), query.width(), query.height());
        objects.startMillis = query.startMillis() - SolarSystemObjects.OBSERVING_SPAN_MARGIN_MILLIS;
        objects.endMillis = query.endMillis() + SolarSystemObjects.OBSERVING_SPAN_MARGIN_MILLIS;
        objects.magnitudeLimit = query.magnitudeLimit();
        objects.observer = query.observer().description();
        objects.observerKey = query.observer().key();
        objects.source = "JPL SB-Ident";
        return objects;
    }
}
