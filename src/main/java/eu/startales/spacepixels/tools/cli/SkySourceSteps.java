package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.config.SpacePixelsDetectionProfile;
import eu.startales.spacepixels.detection.ExcludedAreas;
import eu.startales.spacepixels.detection.FrameExclusions;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.fits.WcsSolutionResolver;
import eu.startales.spacepixels.platesolve.PlateSolutionCorrection;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.skycatalog.SkyCatalogueStore;
import eu.startales.spacepixels.skycatalog.SkyProjection;
import eu.startales.spacepixels.solarsystem.SolarSystemObjects;
import eu.startales.spacepixels.solarsystem.SolarSystemStore;
import eu.startales.spacepixels.util.DebugOutput;
import eu.startales.spacepixels.util.SkyMath;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.core.DataArea;
import io.github.ppissias.jtransient.core.MasterReferenceAnalyzer;
import io.github.ppissias.jtransient.core.PixelEncoding;
import io.github.ppissias.jtransient.core.SourceExtractor;
import io.github.ppissias.jtransient.engine.ExcludedArea;
import io.github.ppissias.jtransient.engine.ImageFrame;
import io.github.ppissias.jtransient.engine.JTransientEngine;
import io.github.ppissias.jtransient.model.DetectedObject;
import io.github.ppissias.jtransient.model.Pixel;
import nom.tam.fits.Fits;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Stage 3 object-vetting commands ({@code sky} and {@code sources}): pixel/sky coordinate conversion and local
 * sidecar lookups (Gaia stars, VSX variables, SIMBAD deep-sky objects, predicted solar-system bodies, excluded areas),
 * and single-frame or master-stack source extraction through JTransient's {@link SourceExtractor} and
 * {@link MasterReferenceAnalyzer}.
 */
final class SkySourceSteps {
    static final double DEFAULT_SKY_RADIUS_ARCSEC = 15.0;
    static final double DEFAULT_AROUND_RADIUS_PIXELS = 100.0;
    static final int DEFAULT_SOURCES_LIMIT = 200;
    private static final int SATURATION_ADU_THRESHOLD = 65_000;

    /** Stateless. */
    private SkySourceSteps() { }

    /**
     * Converts pixel and/or sky coordinates on one frame through the session's Gaia-corrected WCS and lists nearby
     * catalogue stars, variables, deep-sky objects, predicted solar-system bodies and excluded areas from saved
     * session sidecars.
     */
    static Map<String, Object> sky(File folder, String frameSpec, String atSpec, String skySpec, double radiusArcsec) throws Exception {
        InspectSteps.requireDirectory(folder);
        if (!(radiusArcsec > 0)) {
            throw new CliException(CliException.INVALID_INPUT, "--radius must be a positive number of arcseconds.");
        }
        List<double[]> pixelInputs = parseCoordinateList(atSpec, "--at", "x,y");
        List<double[]> skyInputs = parseCoordinateList(skySpec, "--sky", "ra,dec");
        if (pixelInputs.isEmpty() && skyInputs.isEmpty()) {
            throw new CliException(CliException.INVALID_INPUT, "Give --at <x,y> and/or --sky <ra,dec>.");
        }
        FitsFileInformation[] files = InspectSteps.readFiles(folder);
        if (files.length == 0) {
            throw new CliException(CliException.INVALID_INPUT, "No FITS frames found in " + folder + ".");
        }
        int frameIdx = resolveFrameIndex(files, frameSpec);
        FitsFileInformation frame = files[frameIdx];
        int width = frame.getSizeWidth(), height = frame.getSizeHeight();
        long midMillis = midExposureMillis(frame);

        PlateSolutionCorrection correction = PlateSolutionCorrection.load(folder);
        WcsSolutionResolver.ResolvedWcsSolution resolved = WcsSolutionResolver.resolve(frame, files, correction);
        if (resolved == null && !skyInputs.isEmpty()) {
            throw new CliException(CliException.NEEDS_OPTION, "No plate solution for " + folder.getName() + ": run 'solve' first.");
        }
        WcsCoordinateTransformer wcs = resolved == null ? null : resolved.getTransformer();
        double pixelScale = wcs == null ? Double.NaN : pixelScaleArcsec(wcs, width / 2.0, height / 2.0);

        SkyCatalogue catalogue = SkyCatalogueStore.load(folder);
        SolarSystemObjects solarSystem = SolarSystemStore.load(folder);
        ExcludedAreas excluded = ExcludedAreas.load(folder);
        if (excluded != null && !excluded.fits(width, height)) excluded = null;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("folder", folder.getAbsolutePath());
        out.put("frame", frameIdx + 1);
        out.put("file", frame.getFileName());
        if (midMillis > 0) out.put("time", Instant.ofEpochMilli(midMillis).toString());
        out.put("width", width);
        out.put("height", height);
        out.put("radiusArcsec", WorkspaceSession.round(radiusArcsec));
        out.put("wcs", describeWcs(resolved, correction, pixelScale));
        out.put("sidecars", describeSidecars(catalogue, solarSystem, excluded));

        List<Map<String, Object>> queries = new ArrayList<>();
        for (double[] xy : pixelInputs) {
            queries.add(queryAt("pixel", xy[0], xy[1], null, null, wcs, width, height, midMillis,
                    radiusArcsec, catalogue, solarSystem, excluded));
        }
        for (double[] radec : skyInputs) {
            queries.add(queryAt("sky", null, null, radec[0], radec[1], wcs, width, height, midMillis,
                    radiusArcsec, catalogue, solarSystem, excluded));
        }
        out.put("queries", queries);
        return out;
    }

    private static Map<String, Object> queryAt(String inputKind, Double pixelX, Double pixelY, Double skyRa, Double skyDec,
                                               WcsCoordinateTransformer wcs, int width, int height, long midMillis,
                                               double radiusArcsec, SkyCatalogue catalogue,
                                               SolarSystemObjects solarSystem, ExcludedAreas excluded) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("input", inputKind);
        Double x = pixelX, y = pixelY, ra = skyRa, dec = skyDec;
        if (wcs != null) {
            if ("pixel".equals(inputKind)) {
                var sky = wcs.pixelToSky(x, y);
                if (sky != null) { ra = sky.getRaDegrees(); dec = sky.getDecDegrees(); }
            } else {
                double[] px = wcs.skyToPixel(ra, dec);
                if (px != null) { x = px[0]; y = px[1]; }
            }
        }
        q.put("x", x == null ? null : WorkspaceSession.round(x));
        q.put("y", y == null ? null : WorkspaceSession.round(y));
        if (x != null && y != null) {
            boolean inside = x >= 0 && y >= 0 && x < width && y < height;
            double edge = Math.min(Math.min(x, y), Math.min(width - 1 - x, height - 1 - y));
            q.put("insideFrame", inside);
            q.put("edgeDistancePixels", WorkspaceSession.round(edge));
            q.put("excludedArea", checkExcludedArea(x, y, excluded));
        }
        q.put("raDegrees", ra == null ? null : roundSky(ra));
        q.put("decDegrees", dec == null ? null : roundSky(dec));

        if (ra != null && dec != null) {
            if (catalogue != null) {
                q.put("stars", nearbyStars(catalogue, ra, dec, x, y, wcs, midMillis, radiusArcsec));
                q.put("variables", nearbyVariables(catalogue, ra, dec, radiusArcsec));
                q.put("deepSky", nearbyDeepSky(catalogue, ra, dec, radiusArcsec));
            }
            if (solarSystem != null && midMillis > 0) {
                q.put("solarSystem", nearbySolarSystem(solarSystem, ra, dec, x, y, wcs, midMillis, radiusArcsec));
            }
        }
        return q;
    }

    private static Map<String, Object> checkExcludedArea(double x, double y, ExcludedAreas excluded) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (excluded == null || excluded.isEmpty()) {
            m.put("inside", false);
            return m;
        }
        double bestDist = Double.POSITIVE_INFINITY;
        int bestIndex = -1;
        for (int i = 0; i < excluded.areas().size(); i++) {
            ExcludedArea a = excluded.areas().get(i);
            double dx = x < a.x() ? a.x() - x : (x > a.x() + a.width() ? x - (a.x() + a.width()) : 0);
            double dy = y < a.y() ? a.y() - y : (y > a.y() + a.height() ? y - (a.y() + a.height()) : 0);
            double d = Math.hypot(dx, dy);
            if (d < bestDist) { bestDist = d; bestIndex = i; }
        }
        ExcludedArea nearest = excluded.areas().get(bestIndex);
        m.put("inside", bestDist == 0);
        m.put("distancePixels", WorkspaceSession.round(bestDist));
        m.put("areaIndex", bestIndex);
        m.put("derived", excluded.isDerived(bestIndex));
        m.put("rectangle", Map.of("x", nearest.x(), "y", nearest.y(), "width", nearest.width(), "height", nearest.height()));
        return m;
    }

    private static List<Map<String, Object>> nearbyStars(SkyCatalogue catalogue, double ra, double dec, Double x, Double y,
                                                         WcsCoordinateTransformer wcs, long midMillis, double radiusArcsec) {
        record Hit(SkyCatalogue.Star star, double sRa, double sDec, double sep, Double pxDist) { }
        long epoch = catalogue.gaiaEpochMillis();
        List<Hit> hits = new ArrayList<>();
        for (SkyCatalogue.Star star : catalogue.stars) {
            double[] pos = SkyProjection.starSky(star, midMillis, epoch);
            double sep = SkyMath.separationArcsec(ra, dec, pos[0], pos[1]);
            if (sep <= radiusArcsec) {
                Double pxDist = null;
                if (wcs != null && x != null && y != null) {
                    double[] px = wcs.skyToPixel(pos[0], pos[1]);
                    if (px != null) pxDist = Math.hypot(px[0] - x, px[1] - y);
                }
                hits.add(new Hit(star, pos[0], pos[1], sep, pxDist));
            }
        }
        hits.sort(Comparator.comparingDouble(Hit::sep));
        List<Map<String, Object>> list = new ArrayList<>();
        for (Hit h : hits) {
            Map<String, Object> m = new LinkedHashMap<>();
            String desig = catalogue.starDesignation(h.star());
            if (desig != null) m.put("designation", desig);
            m.put("raDegrees", roundSky(h.sRa()));
            m.put("decDegrees", roundSky(h.sDec()));
            m.put("g", WorkspaceSession.round(h.star().g));
            if (h.star().bpRp != null && Double.isFinite(h.star().bpRp)) m.put("bpRp", WorkspaceSession.round(h.star().bpRp));
            m.put("offsetArcsec", WorkspaceSession.round(h.sep()));
            if (h.pxDist() != null) m.put("offsetPixels", WorkspaceSession.round(h.pxDist()));
            list.add(m);
        }
        return list;
    }

    private static List<Map<String, Object>> nearbyVariables(SkyCatalogue catalogue, double ra, double dec, double radiusArcsec) {
        record Hit(SkyCatalogue.VariableStar v, double sep) { }
        List<Hit> hits = new ArrayList<>();
        for (SkyCatalogue.VariableStar v : catalogue.variables) {
            double sep = SkyMath.separationArcsec(ra, dec, v.ra, v.dec);
            if (sep <= radiusArcsec) hits.add(new Hit(v, sep));
        }
        hits.sort(Comparator.comparingDouble(Hit::sep));
        List<Map<String, Object>> list = new ArrayList<>();
        for (Hit h : hits) {
            var v = h.v();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", v.name);
            if (v.type != null) m.put("type", v.type);
            m.put("raDegrees", roundSky(v.ra));
            m.put("decDegrees", roundSky(v.dec));
            if (v.max != null) m.put("max", WorkspaceSession.round(v.max));
            if (v.min != null) m.put(v.minIsAmplitude ? "amplitude" : "min", WorkspaceSession.round(v.min));
            if (v.band != null) m.put("band", v.band);
            if (v.periodDays != null) m.put("periodDays", WorkspaceSession.round(v.periodDays));
            m.put("offsetArcsec", WorkspaceSession.round(h.sep()));
            list.add(m);
        }
        return list;
    }

    private static List<Map<String, Object>> nearbyDeepSky(SkyCatalogue catalogue, double ra, double dec, double radiusArcsec) {
        record Hit(SkyCatalogue.DeepSkyObject dso, double sep, boolean insideExtent) { }
        List<Hit> hits = new ArrayList<>();
        for (SkyCatalogue.DeepSkyObject dso : catalogue.deepSky) {
            double sep = SkyMath.separationArcsec(ra, dec, dso.ra, dso.dec);
            double extentRadius = dso.majorArcmin != null && dso.majorArcmin > 0 ? dso.majorArcmin * 30.0 : 0.0;
            if (sep <= Math.max(radiusArcsec, extentRadius)) {
                hits.add(new Hit(dso, sep, extentRadius > 0 && sep <= extentRadius));
            }
        }
        hits.sort(Comparator.comparingDouble(Hit::sep));
        List<Map<String, Object>> list = new ArrayList<>();
        for (Hit h : hits) {
            var d = h.dso();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", d.name);
            if (d.commonName != null) m.put("commonName", d.commonName);
            if (d.type != null) {
                m.put("type", d.type);
                m.put("typeName", SkyProjection.deepSkyTypeName(d.type));
            }
            if (d.majorArcmin != null) m.put("majorArcmin", WorkspaceSession.round(d.majorArcmin));
            m.put("offsetArcsec", WorkspaceSession.round(h.sep()));
            if (h.insideExtent()) m.put("insideExtent", true);
            list.add(m);
        }
        return list;
    }

    private static List<Map<String, Object>> nearbySolarSystem(SolarSystemObjects sso, double ra, double dec,
                                                               Double x, Double y, WcsCoordinateTransformer wcs,
                                                               long midMillis, double radiusArcsec) {
        record Hit(SolarSystemObjects.Body body, SolarSystemObjects.Position pos, double sep, Double pxDist) { }
        List<Hit> hits = new ArrayList<>();
        for (SolarSystemObjects.Body body : sso.bodies) {
            SolarSystemObjects.Position pos = SolarSystemObjects.positionAt(body, midMillis);
            if (pos == null) continue;
            double sep = SkyMath.separationArcsec(ra, dec, pos.ra(), pos.dec());
            if (sep <= radiusArcsec) {
                Double pxDist = null;
                if (wcs != null && x != null && y != null) {
                    double[] px = wcs.skyToPixel(pos.ra(), pos.dec());
                    if (px != null) pxDist = Math.hypot(px[0] - x, px[1] - y);
                }
                hits.add(new Hit(body, pos, sep, pxDist));
            }
        }
        hits.sort(Comparator.comparingDouble(Hit::sep));
        List<Map<String, Object>> list = new ArrayList<>();
        for (Hit h : hits) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", h.body().name);
            m.put("comet", h.body().comet);
            if (h.body().orbitSolution != null) m.put("orbitSolution", h.body().orbitSolution);
            m.put("raDegrees", roundSky(h.pos().ra()));
            m.put("decDegrees", roundSky(h.pos().dec()));
            if (h.pos().magnitude() != null) m.put("magnitude", WorkspaceSession.round(h.pos().magnitude()));
            m.put("offsetArcsec", WorkspaceSession.round(h.sep()));
            if (h.pxDist() != null) m.put("offsetPixels", WorkspaceSession.round(h.pxDist()));
            if (h.pos().raSigmaArcsec() != null) m.put("raSigmaArcsec", WorkspaceSession.round(h.pos().raSigmaArcsec()));
            if (h.pos().decSigmaArcsec() != null) m.put("decSigmaArcsec", WorkspaceSession.round(h.pos().decSigmaArcsec()));
            list.add(m);
        }
        return list;
    }

    /**
     * Extracts sources from one frame (or the session's median stack when {@code stack} is true) using JTransient's
     * {@link SourceExtractor} / {@link MasterReferenceAnalyzer}, optionally filtered around {@code aroundSpec} within
     * {@code radiusPixels}, and cross-matched with the session's Gaia catalogue and corrected WCS when available.
     */
    static Map<String, Object> sources(File folder, String frameSpec, boolean stack, String profilePath, Workspace workspace,
                                       String aroundSpec, Double radiusPixels, int limit, PrintStream log) throws Exception {
        InspectSteps.requireDirectory(folder);
        if (stack && frameSpec != null) {
            throw new CliException(CliException.INVALID_INPUT, "Give --frame or --stack, not both.");
        }
        if (radiusPixels != null && aroundSpec == null) {
            throw new CliException(CliException.INVALID_INPUT, "--radius requires --around <x,y>.");
        }
        if (radiusPixels != null && !(radiusPixels > 0)) {
            throw new CliException(CliException.INVALID_INPUT, "--radius must be positive.");
        }
        if (limit < 0) {
            throw new CliException(CliException.INVALID_INPUT, "--limit must be 0 (all) or positive.");
        }
        double[] around = null;
        if (aroundSpec != null) {
            List<double[]> parsed = parseCoordinateList(aroundSpec, "--around", "x,y");
            if (parsed.size() != 1) throw new CliException(CliException.INVALID_INPUT, "--around takes one x,y position.");
            around = parsed.getFirst();
        }
        double searchRadius = radiusPixels != null ? radiusPixels : DEFAULT_AROUND_RADIUS_PIXELS;

        SpacePixelsDetectionProfile profile = InspectSteps.loadProfile(profilePath, workspace);
        FitsFileInformation[] files = InspectSteps.readFiles(folder);
        if (files.length == 0) {
            throw new CliException(CliException.INVALID_INPUT, "No FITS frames found in " + folder + ".");
        }
        DetectionConfig config = profile.getDetectionConfig().clone();
        List<ExcludedArea> areas = InspectSteps.excludedAreas(folder, files);
        List<int[]> excludedRects = ExcludedAreas.rectangles(areas);
        PlateSolutionCorrection correction = PlateSolutionCorrection.load(folder);
        SkyCatalogue catalogue = SkyCatalogueStore.load(folder);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("folder", folder.getAbsolutePath());

        short[][] image;
        List<DetectedObject> extracted;
        FitsFileInformation referenceFrame;
        long midMillis;
        if (stack) {
            referenceFrame = files[files.length / 2];
            midMillis = midExposureMillis(referenceFrame);
            FrameExclusions excludedFrames = FrameExclusions.load(folder);
            log.println(folder.getName() + ": building median stack from " + files.length + " frames");
            List<ImageFrame> loaded = loadFrames(files, excludedFrames);
            try (var engine = new JTransientEngine(); var diag = DebugOutput.openEngineDiagnostics()) {
                JTransientEngine.MasterStackResult stackResult = engine.generateMasterStackWithDetails(loaded, config,
                        (pct, msg) -> { if (pct == 100 || pct % 25 == 0) log.println("  " + msg); }, areas);
                if (stackResult == null || stackResult.masterStack == null) {
                    throw new CliException(CliException.INTERNAL, "Median stack could not be built (too few usable frames).");
                }
                image = stackResult.masterStack;
                var analysis = MasterReferenceAnalyzer.analyzeFromMasterStack(image, config, excludedRects);
                extracted = analysis.masterStars;
                out.put("mode", "stack");
                out.put("keptFrames", stackResult.keptFrames.size());
                out.put("rejectedFrames", stackResult.rejectedFrames.size());
            }
        } else {
            int frameIdx = resolveFrameIndex(files, frameSpec);
            referenceFrame = files[frameIdx];
            midMillis = midExposureMillis(referenceFrame);
            image = readPixels(referenceFrame);
            DataArea area = DataArea.ofFrame(image).excluding(excludedRects);
            log.println(folder.getName() + ": extracting sources in frame " + (frameIdx + 1) + " (" + referenceFrame.getFileName() + ")");
            SourceExtractor.ExtractionResult result = SourceExtractor.extractSources(
                    image, config.detectionSigmaMultiplier, config.minDetectionPixels, config, area, area);
            extracted = result.objects;
            out.put("mode", "frame");
            out.put("frame", frameIdx + 1);
            out.put("file", referenceFrame.getFileName());
            if (midMillis > 0) out.put("time", Instant.ofEpochMilli(midMillis).toString());
            Map<String, Object> bg = new LinkedHashMap<>();
            bg.put("median", InspectSteps.finite(result.backgroundMetrics.median));
            bg.put("sigma", InspectSteps.finite(result.backgroundMetrics.sigma));
            bg.put("seedThreshold", InspectSteps.finite(result.seedThreshold));
            bg.put("growThreshold", InspectSteps.finite(result.growThreshold));
            out.put("background", bg);
        }

        WcsSolutionResolver.ResolvedWcsSolution resolved = WcsSolutionResolver.resolve(referenceFrame, files, correction);
        WcsCoordinateTransformer wcs = resolved == null ? null : resolved.getTransformer();
        double pixelScale = wcs == null ? Double.NaN : pixelScaleArcsec(wcs, image[0].length / 2.0, image.length / 2.0);
        out.put("width", image[0].length);
        out.put("height", image.length);
        out.put("wcs", describeWcs(resolved, correction, pixelScale));
        if (around != null) {
            out.put("around", Map.of("x", WorkspaceSession.round(around[0]), "y", WorkspaceSession.round(around[1]),
                    "radiusPixels", WorkspaceSession.round(searchRadius)));
        }

        // Pre-project catalogue stars once when catalogue + WCS exist so nearest-star lookup is fast.
        List<ProjectedStar> projectedStars = projectStars(catalogue, wcs, midMillis);

        record Scored(DetectedObject obj, double dist) { }
        List<Scored> filtered = new ArrayList<>();
        for (DetectedObject obj : extracted) {
            double dist = around == null ? 0.0 : Math.hypot(obj.x - around[0], obj.y - around[1]);
            if (around == null || dist <= searchRadius) filtered.add(new Scored(obj, dist));
        }
        if (around != null) {
            filtered.sort(Comparator.comparingDouble(Scored::dist));
        } else {
            filtered.sort((a, b) -> Double.compare(b.obj().totalFlux, a.obj().totalFlux));
        }
        int totalMatching = filtered.size();
        int take = limit == 0 ? totalMatching : Math.min(limit, totalMatching);
        List<Map<String, Object>> sourceList = new ArrayList<>(take);
        for (int i = 0; i < take; i++) {
            Scored sc = filtered.get(i);
            DetectedObject o = sc.obj();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("x", WorkspaceSession.round(o.x));
            m.put("y", WorkspaceSession.round(o.y));
            if (around != null) m.put("distancePixels", WorkspaceSession.round(sc.dist()));
            Double ra = null, dec = null;
            if (wcs != null) {
                var sky = wcs.pixelToSky(o.x, o.y);
                if (sky != null) {
                    ra = sky.getRaDegrees();
                    dec = sky.getDecDegrees();
                    m.put("raDegrees", roundSky(ra));
                    m.put("decDegrees", roundSky(dec));
                }
            }
            m.put("totalFlux", InspectSteps.finite(o.totalFlux));
            m.put("peakSigma", InspectSteps.finite(o.peakSigma));
            m.put("integratedSigma", InspectSteps.finite(o.integratedSigma));
            int peakAdu = peakAdu(image, o);
            if (peakAdu >= 0) {
                m.put("peakAdu", peakAdu);
                if (peakAdu >= SATURATION_ADU_THRESHOLD) m.put("saturated", true);
            }
            m.put("pixelCount", o.pixelCount);
            m.put("fwhm", InspectSteps.finite(o.fwhm));
            m.put("elongation", InspectSteps.finite(o.elongation));
            m.put("axisRatio", InspectSteps.finite(o.axisRatio));
            m.put("majorExtent", InspectSteps.finite(o.majorExtent));
            m.put("minorExtent", InspectSteps.finite(o.minorExtent));
            m.put("fillFactor", InspectSteps.finite(o.fillFactor));
            m.put("angleDegrees", InspectSteps.finite(Math.toDegrees(o.angle)));
            m.put("isStreak", o.isStreak);
            if (!projectedStars.isEmpty()) {
                double matchRadiusPx = Math.max(5.0, Double.isFinite(o.fwhm) ? 1.5 * o.fwhm : 5.0);
                Map<String, Object> match = nearestStar(projectedStars, catalogue, o.x, o.y, ra, dec, matchRadiusPx);
                if (match != null) m.put("gaiaMatch", match);
            }
            sourceList.add(m);
        }

        out.put("totalExtracted", extracted.size());
        if (around != null) out.put("matchingRegion", totalMatching);
        out.put("returned", sourceList.size());
        out.put("sources", sourceList);
        return out;
    }

    private record ProjectedStar(SkyCatalogue.Star star, double ra, double dec, double x, double y) { }

    private static List<ProjectedStar> projectStars(SkyCatalogue catalogue, WcsCoordinateTransformer wcs, long midMillis) {
        if (catalogue == null || wcs == null || catalogue.stars.isEmpty()) return List.of();
        long epoch = catalogue.gaiaEpochMillis();
        List<ProjectedStar> list = new ArrayList<>(catalogue.stars.size());
        for (SkyCatalogue.Star s : catalogue.stars) {
            double[] sky = SkyProjection.starSky(s, midMillis, epoch);
            double[] px = wcs.skyToPixel(sky[0], sky[1]);
            if (px != null) list.add(new ProjectedStar(s, sky[0], sky[1], px[0], px[1]));
        }
        return list;
    }

    private static Map<String, Object> nearestStar(List<ProjectedStar> stars, SkyCatalogue catalogue,
                                                   double x, double y, Double ra, Double dec, double maxPixels) {
        ProjectedStar best = null;
        double bestDist = maxPixels;
        for (ProjectedStar s : stars) {
            if (Math.abs(s.x() - x) > bestDist || Math.abs(s.y() - y) > bestDist) continue;
            double d = Math.hypot(s.x() - x, s.y() - y);
            if (d <= bestDist) { bestDist = d; best = s; }
        }
        if (best == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        String desig = catalogue.starDesignation(best.star());
        if (desig != null) m.put("designation", desig);
        m.put("g", WorkspaceSession.round(best.star().g));
        if (best.star().bpRp != null && Double.isFinite(best.star().bpRp)) m.put("bpRp", WorkspaceSession.round(best.star().bpRp));
        m.put("offsetPixels", WorkspaceSession.round(bestDist));
        if (ra != null && dec != null) {
            m.put("offsetArcsec", WorkspaceSession.round(SkyMath.separationArcsec(ra, dec, best.ra(), best.dec())));
        }
        return m;
    }

    private static int peakAdu(short[][] image, DetectedObject o) {
        int h = image.length, w = image[0].length;
        int best = -1;
        if (o.rawPixels != null && !o.rawPixels.isEmpty()) {
            for (Pixel p : o.rawPixels) {
                if (p.y >= 0 && p.y < h && p.x >= 0 && p.x < w) {
                    int v = PixelEncoding.toShiftedPositiveInt(image[p.y][p.x]);
                    if (v > best) best = v;
                }
            }
            return best;
        }
        int cx = (int) Math.round(o.x), cy = (int) Math.round(o.y);
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int px = cx + dx, py = cy + dy;
                if (py >= 0 && py < h && px >= 0 && px < w) {
                    int v = PixelEncoding.toShiftedPositiveInt(image[py][px]);
                    if (v > best) best = v;
                }
            }
        }
        return best;
    }

    private static List<ImageFrame> loadFrames(FitsFileInformation[] files, FrameExclusions excluded) throws Exception {
        List<ImageFrame> list = new ArrayList<>(files.length);
        for (int i = 0; i < files.length; i++) {
            short[][] pixels = readPixels(files[i]);
            list.add(new ImageFrame(i, files[i].getFileName(), pixels, files[i].getObservationTimestamp(),
                    files[i].getExposureDurationMillis(), excluded != null && excluded.isExcluded(files[i].getFileName())));
        }
        return list;
    }

    private static short[][] readPixels(FitsFileInformation file) throws Exception {
        if (!file.isMonochrome()) {
            throw new CliException(CliException.INVALID_INPUT, "Requires unsigned-16-bit monochrome FITS: " + file.getFileName());
        }
        try (Fits fits = new Fits(new File(file.getFilePath()))) {
            Object kernel = FitsInput.getImageHDU(fits).getKernel();
            if (!(kernel instanceof short[][] pixels)) {
                throw new CliException(CliException.INVALID_INPUT, "Requires unsigned-16-bit monochrome FITS: " + file.getFileName());
            }
            return pixels;
        } catch (IOException unreadable) {
            throw new CliException(CliException.INTERNAL, "Could not read " + file.getFileName() + ": " + unreadable.getMessage());
        }
    }

    private static int resolveFrameIndex(FitsFileInformation[] files, String spec) {
        if (spec == null || spec.isBlank()) return files.length / 2;
        String trimmed = spec.strip();
        if (trimmed.chars().allMatch(Character::isDigit)) {
            int oneBased = Integer.parseInt(trimmed);
            if (oneBased < 1 || oneBased > files.length) {
                throw new CliException(CliException.INVALID_INPUT, "Frame " + oneBased + " is out of range (1 to " + files.length + ").");
            }
            return oneBased - 1;
        }
        for (int i = 0; i < files.length; i++) {
            if (files[i].getFileName().equals(trimmed)) return i;
        }
        throw new CliException(CliException.INVALID_INPUT, "No frame '" + trimmed + "' in this session.");
    }

    private static long midExposureMillis(FitsFileInformation file) {
        long start = file.getObservationTimestamp();
        if (start <= 0) return -1L;
        long exp = Math.max(0L, file.getExposureDurationMillis());
        return start + exp / 2L;
    }

    private static Map<String, Object> describeWcs(WcsSolutionResolver.ResolvedWcsSolution resolved,
                                                   PlateSolutionCorrection correction, double pixelScale) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", resolved != null);
        if (resolved != null) {
            m.put("corrected", correction != null && correction.enabled);
            m.put("source", resolved.getSourceType());
            if (Double.isFinite(pixelScale)) m.put("pixelScaleArcsec", WorkspaceSession.round(pixelScale));
        }
        return m;
    }

    private static Map<String, Object> describeSidecars(SkyCatalogue catalogue, SolarSystemObjects sso, ExcludedAreas excluded) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (catalogue != null) {
            m.put("skyCatalogue", Map.of("available", true, "gaiaRelease", catalogue.gaiaRelease().code(),
                    "stars", catalogue.stars.size(), "variables", catalogue.variables.size(),
                    "deepSky", catalogue.deepSky.size()));
        } else {
            m.put("skyCatalogue", Map.of("available", false));
        }
        if (sso != null) {
            m.put("solarSystem", Map.of("available", true, "bodies", sso.bodies.size(),
                    "magnitudeLimit", WorkspaceSession.round(sso.magnitudeLimit)));
        } else {
            m.put("solarSystem", Map.of("available", false));
        }
        m.put("excludedAreas", excluded == null ? 0 : excluded.areas().size());
        return m;
    }

    private static double pixelScaleArcsec(WcsCoordinateTransformer wcs, double x, double y) {
        var c = wcs.pixelToSky(x, y);
        var dx = wcs.pixelToSky(x + 1, y);
        if (c == null || dx == null) return Double.NaN;
        return SkyMath.separationArcsec(c.getRaDegrees(), c.getDecDegrees(), dx.getRaDegrees(), dx.getDecDegrees());
    }

    private static List<double[]> parseCoordinateList(String raw, String option, String format) {
        if (raw == null || raw.isBlank()) return List.of();
        List<double[]> out = new ArrayList<>();
        for (String item : raw.split(";")) {
            String trimmed = item.strip();
            if (trimmed.isEmpty()) continue;
            String[] parts = trimmed.split(",");
            if (parts.length != 2) {
                throw new CliException(CliException.INVALID_INPUT, option + " expects " + format + " (semicolon-separated for several), not '" + trimmed + "'.");
            }
            try {
                double a = Double.parseDouble(parts[0].strip());
                double b = Double.parseDouble(parts[1].strip());
                if (!Double.isFinite(a) || !Double.isFinite(b)) throw new NumberFormatException();
                out.add(new double[]{a, b});
            } catch (NumberFormatException bad) {
                throw new CliException(CliException.INVALID_INPUT, option + " expects finite numbers (" + format + "), not '" + trimmed + "'.");
            }
        }
        return out;
    }

    private static double roundSky(double degrees) {
        return Math.round(degrees * 1e7) / 1e7;
    }
}
