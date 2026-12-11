package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;

import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** Serializes the planner's predictions and selected-time pointings without accessing Swing or files. */
final class RecoveryPlanExport {
    /** A scheduled UTC instant and its prediction, which is null when propagation fails. */
    record Row(Instant utc, RecoveryEphemeris.Point point) { }

    /** One ephemeris field with its VOTable unit and datatype. */
    private record Column(String name, String unit, String type) {
        private Column(String name, String unit) {
            this(name, unit, "double");
        }
    }

    private static final List<Column> COLUMNS = List.of(
            new Column("object", "", "unicodeChar"), new Column("utc", "", "unicodeChar"),
            new Column("observer", "", "unicodeChar"), new Column("frame", "", "unicodeChar"),
            new Column("ra_deg", "deg"), new Column("dec_deg", "deg"),
            new Column("motion_arcsec_per_min", "arcsec/min"), new Column("motion_pa_deg", "deg"),
            new Column("altitude_deg", "deg"), new Column("azimuth_deg", "deg"),
            new Column("sun_altitude_deg", "deg"), new Column("moon_separation_deg", "deg"),
            new Column("moon_illumination_percent", "%"), new Column("delta_v_mag", "mag"),
            new Column("predicted_v_mag", "mag"), new Column("lov_semimajor_arcmin", "arcmin"),
            new Column("lov_semiminor_arcmin", "arcmin"), new Column("lov_pa_deg", "deg"),
            new Column("status", "", "unicodeChar"));

    private RecoveryPlanExport() { }

    /** Says how many pointings an export holds and whether they cover the whole 3σ ellipse. */
    static String pointingNote(Row row, RecoveryPlanner.CameraContext camera) {
        if (camera == null || !camera.hasFov()) return "1 pointing · camera field unknown";
        var plan = RecoveryEphemeris.mosaicPlan(row.point().direction(), row.point().ellipse(), camera.narrowSideArcmin(),
                RecoveryEphemeris.EXPORT_PANELS_PER_SIDE);
        if (plan.singleFrame()) return "1 pointing · one camera field covers the 3σ ellipse";
        if (plan.panels().size() < plan.totalPanels()) {
            return "The middle " + plan.panels().size() + " of " + plan.totalPanels() + " pointings · the 3σ ellipse is longer";
        }
        return plan.totalPanels() + " pointings · they cover the whole 3σ ellipse";
    }

    /** Writes one CSV record per plan instant, with blank values for unavailable quantities. */
    static String csv(String id, ObservingSite site, List<Row> rows) {
        StringBuilder out = new StringBuilder();
        csvLine(out, COLUMNS.stream().map(Column::name).toArray());
        for (Row row : rows) csvLine(out, values(id, site, row));
        return out.toString();
    }

    /** Writes an IVOA VOTable with typed fields, units, and FK5 J2000 coordinate metadata. */
    static String votable(String id, ObservingSite site, List<Row> rows) {
        StringBuilder out = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <VOTABLE version="1.4" xmlns="http://www.ivoa.net/xml/VOTable/v1.3">
                  <COOSYS ID="j2000" system="eq_FK5" equinox="J2000"/>
                  <RESOURCE>
                    <TABLE name="Recovery ephemeris">
                      <DESCRIPTION>Predicted pointings. Position angles are measured east of north.</DESCRIPTION>
                """);
        for (Column column : COLUMNS) {
            out.append("      <FIELD name=\"").append(column.name()).append("\" datatype=\"")
                    .append(column.type()).append('"');
            if (column.type().equals("unicodeChar")) out.append(" arraysize=\"*\"");
            if (!column.unit().isEmpty()) out.append(" unit=\"").append(column.unit()).append('"');
            if (column.name().equals("ra_deg")) out.append(" ref=\"j2000\" ucd=\"pos.eq.ra;meta.main\"");
            if (column.name().equals("dec_deg")) out.append(" ref=\"j2000\" ucd=\"pos.eq.dec;meta.main\"");
            out.append("/>\n");
        }
        out.append("      <DATA><TABLEDATA>\n");
        for (Row row : rows) {
            out.append("        <TR>");
            for (Object value : values(id, site, row)) {
                out.append("<TD>").append(xml(valueText(value))).append("</TD>");
            }
            out.append("</TR>\n");
        }
        return out.append("      </TABLEDATA></DATA>\n    </TABLE>\n  </RESOURCE>\n</VOTABLE>\n").toString();
    }

    /** Writes a sky overlay including the nominal position and the optional LOV search fields. */
    static String regions(String id, ObservingSite site, Row row, RecoveryPlanner.CameraContext camera) {
        StringBuilder out = new StringBuilder("# Region file format: DS9 version 4.1\n# ")
                .append(label(id)).append(" ").append(row.utc()).append(" ").append(label(observer(site)))
                .append("\nfk5\n");
        var point = row.point();
        var direction = point.direction();
        regionPoint(out, direction, "Predicted center");
        var ellipse = point.ellipse();
        if (ellipse != null && ellipse.semiMinorArcmin() > 0) {
            // DS9 measures the first axis from the positive longitude axis towards latitude.
            out.append("ellipse(").append(direction.ra()).append(',').append(direction.dec()).append(',')
                    .append(ellipse.semiMajorArcmin()).append("',").append(ellipse.semiMinorArcmin())
                    .append("',").append(90 - ellipse.paDegrees()).append(") # text={LOV 3σ}\n");
        }
        for (var panel : mosaic(point, camera)) {
            if (panel.offsetArcmin() != 0) regionPoint(out, panel.direction(), panel.label());
        }
        return out.toString();
    }

    /** Writes a Telescopius mosaic CSV for import as fixed pointings at the chosen UTC. */
    static String pointings(String id, Row row, RecoveryPlanner.CameraContext camera) {
        StringBuilder out = new StringBuilder();
        csvLine(out, "Pane", "RA", "DEC", "Position Angle (East)", "Pane width (arcmins)",
                "Pane height (arcmins)", "Overlap", "Row", "Column");
        var point = row.point();
        var panels = mosaic(point, camera);
        String name = label(id) + " " + row.utc();
        if (panels.isEmpty()) {
            pointing(out, name, point.direction(), camera, "0%", 1);
        } else {
            panels = panels.stream().sorted(Comparator.comparingDouble(RecoveryEphemeris.MosaicPanel::offsetArcmin))
                    .toList();
            for (int i = 0; i < panels.size(); i++) {
                var panel = panels.get(i);
                pointing(out, name + " " + panel.label(), panel.direction(), camera, "20%", i + 1);
            }
        }
        return out.toString();
    }

    /** Uses the planner's existing search-field geometry when a mosaic is needed. */
    private static List<RecoveryEphemeris.MosaicPanel> mosaic(RecoveryEphemeris.Point point,
                                                               RecoveryPlanner.CameraContext camera) {
        if (camera == null || !camera.hasFov()) return List.of();
        var plan = RecoveryEphemeris.mosaicPlan(point.direction(), point.ellipse(), camera.narrowSideArcmin(),
                RecoveryEphemeris.EXPORT_PANELS_PER_SIDE);
        return plan.singleFrame() ? List.of() : plan.panels();
    }

    /** Converts J2000 sexagesimal coordinates to the Telescopius mosaic notation. */
    private static void pointing(StringBuilder out, String name, RecoveryEphemeris.Direction direction,
                                  RecoveryPlanner.CameraContext camera, String overlap, int column) {
        String[] ra = WcsCoordinateTransformer.formatRa(direction.ra()).split(":");
        String[] dec = WcsCoordinateTransformer.formatDec(direction.dec()).split(":");
        boolean hasFov = camera != null && camera.hasFov();
        csvLine(out, name, ra[0] + "hr " + ra[1] + "' " + ra[2] + "\"",
                dec[0] + "º " + dec[1] + "' " + dec[2] + "\"", 0,
                hasFov ? camera.fovWidthArcmin() : 0, hasFov ? camera.fovHeightArcmin() : 0, overlap, 1, column);
    }

    /** Writes a labeled sky point in decimal degrees. */
    private static void regionPoint(StringBuilder out, RecoveryEphemeris.Direction direction, String name) {
        out.append("point(").append(direction.ra()).append(',').append(direction.dec())
                .append(") # point=cross text={").append(label(name)).append("}\n");
    }

    /** Maps plan quantities into the shared table column order. */
    private static Object[] values(String id, ObservingSite site, Row row) {
        var point = row.point();
        if (point == null) {
            Object[] result = new Object[COLUMNS.size()];
            result[0] = id;
            result[1] = row.utc();
            result[2] = observer(site);
            result[3] = "J2000";
            result[result.length - 1] = "propagation_failed";
            return result;
        }
        var ellipse = point.ellipse();
        return new Object[]{id, row.utc(), observer(site), "J2000", point.direction().ra(),
                point.direction().dec(), point.motion(), point.pa(), point.altitude(), point.azimuth(),
                point.sunAltitude(), point.moonSeparationDeg(), point.moonIlluminationPercent(),
                point.deltaMagnitude(), point.predictedMagnitude(), ellipse == null ? null : ellipse.semiMajorArcmin(),
                ellipse == null ? null : ellipse.semiMinorArcmin(), ellipse == null ? null : ellipse.paDegrees(), "ok"};
    }

    /** Describes the origin of the prediction without embedding private observer coordinates. */
    private static String observer(ObservingSite site) {
        return site == null ? "geocentric" : "topocentric (" + site.source() + ")";
    }

    /** Writes one CSV record and doubles embedded quotes. */
    private static void csvLine(StringBuilder out, Object... values) {
        out.append(Arrays.stream(values).map(RecoveryPlanExport::valueText)
                .map(value -> value.matches("[^,\"\\r\\n]*") ? value : "\"" + value.replace("\"", "\"\"") + "\"")
                .collect(Collectors.joining(","))).append("\r\n");
    }

    /** Represents missing numeric and text values as empty cells. */
    private static String valueText(Object value) {
        return value == null || value instanceof Double number && !Double.isFinite(number) ? "" : value.toString();
    }

    /** Escapes XML table cell text. */
    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Keeps IDs on one line and out of DS9 label delimiters. */
    private static String label(String value) {
        return value.replaceAll("[{}\\r\\n]", " ");
    }
}
