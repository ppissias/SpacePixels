package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import org.junit.Test;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.time.Instant;
import java.util.List;

import static org.junit.Assert.*;

/** Checks shared ephemeris columns and the selected-time formats against synthetic predictions. */
public class RecoveryPlanExportTest {
    private static final Instant UTC = Instant.parse("2026-12-11T22:30:00Z");
    private static final RecoveryPlanExport.Row ROW = new RecoveryPlanExport.Row(UTC,
            new RecoveryEphemeris.Point(new RecoveryEphemeris.Direction(180.0, -0.5), 2, 45,
                    null, null, null, 51, 30, null, new RecoveryEphemeris.UncertaintyEllipse(10, 2, 30, 8),
                    8, 0.1, null, 1, 1, 10));

    /** A failed propagation retains its timestamp and empty numeric cells, and XML safely encodes the ID. */
    @Test
    public void tableFormatsPreserveMissingValues() throws Exception {
        var rows = List.of(ROW, new RecoveryPlanExport.Row(UTC.plusSeconds(60), null));
        String csv = RecoveryPlanExport.csv("A,\"B\" & C", null, rows);
        assertTrue(csv.contains("\"A,\"\"B\"\" & C\",2026-12-11T22:30:00Z,geocentric,J2000,180.0,-0.5"));
        assertTrue(csv.endsWith("propagation_failed\r\n"));

        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        var document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(
                RecoveryPlanExport.votable("A,\"B\" & C", null, rows))));
        var fields = document.getElementsByTagNameNS("*", "FIELD");
        var cells = document.getElementsByTagNameNS("*", "TD");
        assertEquals(2 * fields.getLength(), cells.getLength());
        assertEquals("A,\"B\" & C", cells.item(0).getTextContent());
        assertEquals("", cells.item(fields.getLength() + 4).getTextContent());
        assertEquals("propagation_failed", cells.item(cells.getLength() - 1).getTextContent());
    }

    /** A selected epoch exports a correctly oriented ellipse and the same panel positions in both formats. */
    @Test
    public void selectedTimeFormatsUseMosaicCenters() {
        var camera = new RecoveryPlanner.CameraContext(8, 8, 2.5);
        var mosaic = RecoveryEphemeris.mosaicPlan(ROW.point().direction(), ROW.point().ellipse(), 8);
        String regions = RecoveryPlanExport.regions("T1", null, ROW, camera);
        assertTrue(regions.contains("fk5\npoint(180.0,-0.5)"));
        assertTrue(regions.contains("ellipse(180.0,-0.5,10.0',2.0',60.0)"));
        assertEquals(mosaic.panels().size(), regions.lines().filter(line -> line.startsWith("point(")).count());

        String csv = RecoveryPlanExport.pointings("T1", ROW, camera);
        assertEquals(1 + mosaic.panels().size(), csv.lines().count());
        assertTrue(csv.contains("T1 " + UTC));
        String single = RecoveryPlanExport.pointings("T1", ROW, null);
        assertEquals(2, single.lines().count());
        assertTrue(single.contains("\"12hr 00' 00.0\"\"\",\"-00º 30' 00.0\"\"\""));
    }

    /** A long ellipse is exported with every camera field, not only the middle ones the plan text lists. */
    @Test
    public void exportsListEveryMosaicField() {
        var camera = new RecoveryPlanner.CameraContext(8, 8, 2.5);
        var row = new RecoveryPlanExport.Row(UTC, new RecoveryEphemeris.Point(new RecoveryEphemeris.Direction(180.0, -0.5), 2, 45,
                null, null, null, 51, 30, null, new RecoveryEphemeris.UncertaintyEllipse(60, 2, 30, 8), 8, 0.1, null, 1, 1, 10));
        var listed = RecoveryEphemeris.mosaicPlan(row.point().direction(), row.point().ellipse(), 8);
        assertTrue("the plan text lists only the middle fields", listed.panels().size() < listed.totalPanels());
        String csv = RecoveryPlanExport.pointings("T1", row, camera);
        assertEquals(1 + listed.totalPanels(), csv.lines().count());
        String regions = RecoveryPlanExport.regions("T1", null, row, camera);
        assertEquals(listed.totalPanels(), regions.lines().filter(line -> line.startsWith("point(")).count());
        assertEquals(listed.totalPanels() + " pointings · they cover the whole 3σ ellipse", RecoveryPlanExport.pointingNote(row, camera));
        assertEquals("1 pointing · camera field unknown", RecoveryPlanExport.pointingNote(row, null));
    }
}
