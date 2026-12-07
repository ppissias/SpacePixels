package eu.startales.spacepixels.report;

import eu.startales.spacepixels.config.VisualizationSettings;
import eu.startales.spacepixels.fits.FitsFileInformation;

import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.core.CameraFixedRejector;
import io.github.ppissias.jtransient.core.DataArea;
import io.github.ppissias.jtransient.core.ResidualTransientAnalysis;
import io.github.ppissias.jtransient.core.SlowMoverAnalysis;
import io.github.ppissias.jtransient.core.SlowMoverCandidateResult;
import io.github.ppissias.jtransient.core.SlowMoverSummaryTelemetry;
import io.github.ppissias.jtransient.engine.PipelineResult;
import io.github.ppissias.jtransient.model.AnomalyDetection;
import io.github.ppissias.jtransient.model.AnomalyType;
import io.github.ppissias.jtransient.model.DetectedObject;
import io.github.ppissias.jtransient.model.Track;
import io.github.ppissias.jtransient.telemetry.PipelineTelemetry;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Complete, run-owned report inputs and identities, shared by its section writers without live lookups. */
final class DetectionReportContext {
    final VisualizationSettings settings;
    final File exportDir;
    final List<short[][]> rawFrames;
    /** How the animations even out their frames' sky and transparency for display. */
    final EvenFrames evenFrames;
    final FitsFileInformation[] fitsFiles;
    final DetectionConfig config;
    final DetectionReportAstrometry.Context astrometryContext;
    final short[][] masterStackData;
    final short[][] maximumStackData;
    final boolean[][] masterVetoMask;
    final short[][] slowMoverStackData;
    final boolean[][] slowMoverMedianVetoMask;
    final List<SlowMoverCandidateResult> slowMoverCandidateResults;
    final List<DetectedObject> slowMoverCandidates;
    final List<io.github.ppissias.jtransient.core.FaintMoverCandidate> faintMoverCandidates;
    final List<Integer> faintMoverFrames;
    final List<FaintMoverPresentation.Entry> faintMoverPresentation;
    /** The short-trail search's candidates ({@code FT#}), searched frames and presentation, as the point search's above. */
    final List<io.github.ppissias.jtransient.core.FaintMoverCandidate> trailedFaintMoverCandidates;
    final List<Integer> trailedFaintMoverFrames;
    final List<FaintMoverPresentation.Entry> trailedFaintMoverPresentation;
    /** Both searches' findings, the point-like search first; a search that did not run has no telemetry. */
    final List<FaintMoverFindings> faintMoverFindings;
    final SlowMoverSummaryTelemetry slowMoverTelemetry;
    final List<ResidualTransientAnalysis.LocalRescueCandidate> localRescueCandidates;
    final List<ResidualTransientAnalysis.LocalActivityCluster> localActivityClusters;
    final List<AnomalyDetection> anomalies;
    /** How many anomaly cards to draw: the first ones of {@link #anomalies}, by the report dialog or the settings. */
    final int anomalyCards;
    final List<Track> singleStreaks;
    final List<Track> streakTracks;
    final List<Track> movingTargets;
    final TrackFindingIndex trackFindings;
    final List<RescueTrackAssociations.Match> rescueAssociations;
    final KnownSolarSystemReport.Summary knownSolarSystem;
    final ReportData data;
    final DataArea dataArea;
    final String dataAreaText;
    final List<CameraFixedRejector.Group> cameraFixedGroups;
    final ReportProgress progress;
    final ReportRunContext runContext;
    final PipelineTelemetry pipelineTelemetry;
    final List<DetectedObject> masterStars;
    final List<List<DetectedObject>> allTransients;
    final List<List<DetectedObject>> unclassifiedTransients;
    final ResidualTransientAnalysis residualTransientAnalysis;
    final List<ResidualTransientAnalysis.CommonMotionGroup> commonMotionGroups;
    final List<Track> localRescueTracks;
    final DetectionReportSummary summary;
    final AnimationRegistry animations;
    /** The enhanced stack of the kept frames (F18), or null when switched off, impossible or failed. */
    final EnhancedStack enhancedStack;
    /** Why the enhanced stack is missing although it was switched on, or null. */
    final String enhancedStackProblem;
    private VariableStarPresentation variablePresentation;

    /** Builds every shared report input and model before a section can use the context. */
    static DetectionReportContext create(ReportRequest request, File exportDir, ReportProgress progress) {
        return new DetectionReportContext(request, exportDir, progress, true);
    }

    /**
     * Builds the context for a data-only export: the same report data, without the enhanced stack, which only the
     * pictures use.
     */
    static DetectionReportContext createForData(ReportRequest request, File exportDir, ReportProgress progress) {
        return new DetectionReportContext(request, exportDir, progress, false);
    }

    /** Normalizes optional engine outputs while retaining the captured run's settings, WCS and catalogue. */
    private DetectionReportContext(ReportRequest request, File exportDir, ReportProgress progress,
                                   boolean buildEnhancedStack) {
        PipelineResult result = request.result();
        ReportInclusion inclusion = request.inclusion();
        this.settings = request.runContext().options().visualization();
        this.exportDir = exportDir;
        this.rawFrames = request.rawFrames();
        this.fitsFiles = request.fitsFiles();
        this.config = request.config();
        this.runContext = request.runContext();
        this.astrometryContext = runContext.astrometry();
        this.progress = java.util.Objects.requireNonNull(progress, "progress");
        // Extract variables from the PipelineResult and normalize newer track categories for rendering.
        List<Track> tracks = result.tracks != null ? result.tracks : new ArrayList<>();
        this.anomalies = FindingCategory.ANOMALY.included(inclusion)
                ? AnomalyOrder.sorted(result.anomalies)
                : new ArrayList<>();
        this.anomalyCards = inclusion.anomalyCardCount(anomalies.size(), settings.getMaxCategoryItems());
        this.pipelineTelemetry = result.telemetry;
        this.evenFrames = EvenFrames.of(settings, pipelineTelemetry, rawFrames.size());
        this.faintMoverCandidates = FindingCategory.FAINT_MOVER.included(inclusion) ? result.faintMoverCandidates : List.of();
        this.faintMoverFrames = searchedFrames(pipelineTelemetry == null ? null : pipelineTelemetry.faintMoverSearchTelemetry,
                rawFrames.size());
        this.trailedFaintMoverCandidates = FindingCategory.TRAILED_FAINT_MOVER.included(inclusion)
                ? result.trailedFaintMoverCandidates : List.of();
        this.trailedFaintMoverFrames = searchedFrames(pipelineTelemetry == null ? null
                : pipelineTelemetry.trailedFaintMoverSearchTelemetry, rawFrames.size());
        this.masterStackData = result.masterStackData;
        this.maximumStackData = result.maximumStackData;
        this.masterVetoMask = result.masterVetoMask;
        this.masterStars = result.masterStars;
        SlowMoverAnalysis slowMoverAnalysis = result.slowMoverAnalysis != null
                ? result.slowMoverAnalysis
                : SlowMoverAnalysis.empty();
        this.slowMoverStackData = slowMoverAnalysis.maximumStackData != null
                ? slowMoverAnalysis.maximumStackData
                : result.maximumStackData;
        this.slowMoverMedianVetoMask = slowMoverAnalysis.medianMask != null
                ? slowMoverAnalysis.medianMask
                : result.slowMoverMedianVetoMask;
        this.slowMoverCandidateResults = !FindingCategory.SLOW_MOVER.included(inclusion)
                ? java.util.Collections.emptyList()
                : slowMoverAnalysis.candidates != null
                ? slowMoverAnalysis.candidates
                : java.util.Collections.emptyList();
        this.slowMoverCandidates = new ArrayList<>();
        if (FindingCategory.SLOW_MOVER.included(inclusion) && !slowMoverCandidateResults.isEmpty()) {
            for (SlowMoverCandidateResult candidateResult : slowMoverCandidateResults) {
                if (candidateResult != null && candidateResult.object != null) {
                    slowMoverCandidates.add(candidateResult.object);
                }
            }
        } else if (FindingCategory.SLOW_MOVER.included(inclusion) && result.slowMoverCandidates != null) {
            slowMoverCandidates.addAll(result.slowMoverCandidates);
        }
        this.slowMoverTelemetry = !FindingCategory.SLOW_MOVER.included(inclusion) ? null
                : hasMeaningfulSlowMoverTelemetry(slowMoverAnalysis.telemetry)
                ? slowMoverAnalysis.telemetry
                : (pipelineTelemetry != null && pipelineTelemetry.slowMoverTelemetry != null
                ? new SlowMoverSummaryTelemetry(pipelineTelemetry.slowMoverTelemetry)
                : null);
        this.allTransients = result.allTransients;
        this.unclassifiedTransients = result.unclassifiedTransients;
        this.residualTransientAnalysis = result.residualTransientAnalysis != null
                ? result.residualTransientAnalysis
                : ResidualTransientAnalysis.empty();
        this.localRescueCandidates = FindingCategory.LOCAL_RESCUE.included(inclusion)
                ? residualTransientAnalysis.localRescueCandidates
                : java.util.Collections.emptyList();
        this.localActivityClusters = FindingCategory.LOCAL_ACTIVITY.included(inclusion)
                ? residualTransientAnalysis.localActivityClusters
                : java.util.Collections.emptyList();
        this.commonMotionGroups = FindingCategory.COMMON_MOTION.included(inclusion)
                ? residualTransientAnalysis.commonMotionGroups
                : java.util.Collections.emptyList();

        this.trackFindings = TrackFindingIndex.of(tracks);
        this.singleStreaks = trackFindings.singleStreaks();
        this.streakTracks = trackFindings.streakTracks();
        this.movingTargets = trackFindings.movingTargets();
        this.localRescueTracks = new ArrayList<>();

        for (ResidualTransientAnalysis.LocalRescueCandidate candidate : localRescueCandidates) {
            Track residualTrack = ResidualReviewSectionWriter.buildResidualTrack(candidate.points);
            if (residualTrack.points != null && !residualTrack.points.isEmpty()) {
                localRescueTracks.add(residualTrack);
            }
        }

        this.summary = buildDetectionReportSummary(result.tooFewFrames, inclusion);
        this.dataArea = result.dataArea;
        this.cameraFixedGroups = FindingCategory.CAMERA_FIXED.included(inclusion)
                ? result.cameraFixedGroups : Collections.emptyList();
        this.dataAreaText = DataAreaPresentation.describe(result.dataArea, pipelineTelemetry);
        this.animations = new AnimationRegistry();
        this.faintMoverPresentation = FaintMoverPresentation.entries(this, FindingCategory.FAINT_MOVER,
                faintMoverCandidates, faintMoverFrames, pipelineTelemetry == null ? null : pipelineTelemetry.faintMoverSearchTelemetry);
        this.trailedFaintMoverPresentation = FaintMoverPresentation.entries(this, FindingCategory.TRAILED_FAINT_MOVER,
                trailedFaintMoverCandidates, trailedFaintMoverFrames,
                pipelineTelemetry == null ? null : pipelineTelemetry.trailedFaintMoverSearchTelemetry);
        this.faintMoverFindings = List.of(
                new FaintMoverFindings(FindingCategory.FAINT_MOVER, pipelineTelemetry == null ? null
                        : pipelineTelemetry.faintMoverSearchTelemetry, faintMoverCandidates, faintMoverFrames, faintMoverPresentation),
                new FaintMoverFindings(FindingCategory.TRAILED_FAINT_MOVER, pipelineTelemetry == null ? null
                        : pipelineTelemetry.trailedFaintMoverSearchTelemetry, trailedFaintMoverCandidates, trailedFaintMoverFrames,
                        trailedFaintMoverPresentation));
        this.rescueAssociations = RescueTrackAssociations.capture(this);
        this.knownSolarSystem = KnownSolarSystemReport.capture(this);
        this.data = ReportData.create(this, pipelineTelemetry, result.variableStarAnalysis, commonMotionGroups, inclusion);
        EnhancedStack stack = null;
        String problem = null;
        if (buildEnhancedStack && settings.isEnhancedStack() && !result.tooFewFrames && masterStackData != null
                && !rawFrames.isEmpty()) {
            List<short[][]> kept = new ArrayList<>();
            List<Integer> keptIndices = new ArrayList<>();
            for (int i = 0; i < rawFrames.size(); i++) {
                if (!data.rejectedFrames.contains(i)) {
                    kept.add(rawFrames.get(i));
                    keptIndices.add(i);
                }
            }
            progress.step(1, 2, "building the enhanced stack");
            short[][] median = masterStackData;
            int keptCount = kept.size();
            // The same picture is offered at each step of the stack; the live view takes it when its turn has come.
            Runnable picture = () -> eu.startales.spacepixels.detection.RunPreviewScope.offerInBackground(() -> eu.startales.spacepixels.detection.RunPreview.of(
                    eu.startales.spacepixels.detection.PreviewThumbnails.frame(median, settings.getAutoStretchBlackSigma(),
                            settings.getAutoStretchWhiteSigma()),
                    "Report: building the enhanced stack from " + keptCount + " kept frames · picture: their median"));
            picture.run();
            try {
                stack = EnhancedStack.build(kept, masterStackData, dataArea, () -> {
                    progress.step(1, 2, "building the enhanced stack");
                    picture.run();
                });
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CancellationException("The enhanced stack was interrupted");
            } catch (OutOfMemoryError tooLarge) {
                problem = "not enough memory for the enhanced stack";
            } catch (RuntimeException failure) {
                if (eu.startales.spacepixels.util.Cancellation.isCancellation(failure)) {
                    throw failure;
                }
                problem = String.valueOf(failure.getMessage());
            }
            this.keptFrameIndices = List.copyOf(keptIndices);
        } else {
            this.keptFrameIndices = List.of();
        }
        this.enhancedStack = stack;
        this.enhancedStackProblem = problem;
        if (problem != null) {
            java.util.logging.Logger.getLogger(DetectionReportContext.class.getName()).warning(
                    "The enhanced stack was not built (" + problem + "); the field pictures show the median stack.");
        }
    }

    /** The moving objects' light curves, measured once the report data is written; empty until then. */
    ReportLightCurves lightCurves = ReportLightCurves.none();

    /** Original indices of the frames combined into {@link #enhancedStack}, in order; empty without one. */
    final List<Integer> keptFrameIndices;

    /** The enhanced stack drawn for display, made on first use; see {@link #fieldDisplayImage}. */
    private java.awt.image.BufferedImage enhancedFieldPicture;

    /**
     * The grey display picture of the whole field. With an enhanced stack it is that stack under the automatic asinh
     * stretch, which brings out faint detail; it is made once and shared, so callers must not draw on it. Otherwise it
     * is the median stack, or {@code fallback} when there is no median stack, under the report's stretch settings.
     * Pictures that compare a detection with the reference the detection used take {@link #masterStackData} instead.
     */
    synchronized java.awt.image.BufferedImage fieldDisplayImage(short[][] fallback) {
        if (enhancedStack != null) {
            if (enhancedFieldPicture == null) {
                enhancedFieldPicture = eu.startales.spacepixels.fits.DisplayImageRenderer.createAsinhDisplayImage(enhancedStack.pixels);
            }
            return enhancedFieldPicture;
        }
        return TrackVisualizationRenderer.createDisplayImage(masterStackData != null ? masterStackData : fallback, settings);
    }

    /** Width and height of the frames, from the first frame in memory or else the frame files; zero when unknown. */
    int[] frameDimensions() {
        if (rawFrames != null) {
            for (short[][] frame : rawFrames) {
                if (frame != null && frame.length > 0 && frame[0] != null && frame[0].length > 0) {
                    return new int[]{frame[0].length, frame.length};
                }
            }
        }
        if (fitsFiles != null) {
            for (FitsFileInformation fits : fitsFiles) {
                if (fits != null && fits.getSizeWidth() > 0 && fits.getSizeHeight() > 0) {
                    return new int[]{fits.getSizeWidth(), fits.getSizeHeight()};
                }
            }
        }
        return new int[]{0, 0};
    }

    /**
     * The file a report link names (see {@link ReportFiles}), with its folder created.
     *
     * @throws java.io.IOException when the folder cannot be created
     */
    File file(String link) throws java.io.IOException {
        return ReportFiles.file(exportDir, link);
    }

    /** What the pictures of the whole field show, for captions: "enhanced stack" or "median stack". */
    String fieldName() {
        return enhancedStack != null ? "enhanced stack" : "median stack";
    }

    /** Caches the presentation of this run's variable-star analysis for cards, maps and identities. */
    VariableStarPresentation variablePresentation(io.github.ppissias.jtransient.photometry.VariableStarAnalysis analysis) {
        if (variablePresentation == null) variablePresentation = new VariableStarPresentation(this, analysis);
        return variablePresentation;
    }

    /** Returns the catalogue, including its valid absence, resolved when the run was admitted. */
    SessionCatalogue catalogue() {
        return runContext.catalogue();
    }

    /** Returns the captured tuning limit without reading live settings. */
    int autoTuneMaxCandidateFrames() {
        return runContext.options().autoTuneMaxCandidateFrames();
    }

    /** Resolves a category ordinal through this report's prepared identities. */
    String findingId(FindingCategory category, int number) {
        return data.finding(category, number).id();
    }

    /** Uses the prepared anchor, including the variable-star table fallback when no detailed card exists. */
    String findingAnchor(FindingCategory category, int number) {
        return data.finding(category, number).anchor();
    }

    /** Selects representative frames using the report model's quality exclusions. */
    List<Integer> sampleFrames(java.util.Set<Integer> mandatory, int limit) {
        return data.sample(mandatory, limit);
    }

    /** Counts one anomaly category while tolerating absent entries. */
    private static int countAnomaliesOfType(List<AnomalyDetection> anomalies, AnomalyType type) {
        if (anomalies == null || anomalies.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (AnomalyDetection anomaly : anomalies) {
            if (anomaly != null && anomaly.type == type) {
                count++;
            }
        }
        return count;
    }

    /** Summarizes included findings alongside engine diagnostic totals. */
    private DetectionReportSummary buildDetectionReportSummary(boolean tooFewFrames, ReportInclusion inclusion) {
        int slowMoverCandidateCount = slowMoverCandidates == null ? 0 : slowMoverCandidates.size();
        int localRescueCandidateCount = localRescueCandidates.size();
        int localActivityClusterCount = localActivityClusters.size();
        int singleStreakCount = singleStreaks.size();
        int streakTrackCount = streakTracks.size();
        int movingTargetCount = movingTargets.size();
        int confirmedLinkedTrackCount = movingTargetCount + streakTrackCount;
        int returnedTrackCount = pipelineTelemetry != null
                ? pipelineTelemetry.totalTracksFound
                : singleStreakCount + confirmedLinkedTrackCount;
        int masterStarCount = pipelineTelemetry != null
                ? pipelineTelemetry.totalMasterStarsIdentified
                : (masterStars == null ? 0 : masterStars.size());
        int masterMapObjectCount = masterStars == null ? 0 : masterStars.size();
        int anomalyCount = !FindingCategory.ANOMALY.included(inclusion) ? 0
                : pipelineTelemetry != null ? pipelineTelemetry.totalAnomaliesFound : anomalies.size();
        int peakSigmaAnomalyCount = countAnomaliesOfType(anomalies, AnomalyType.PEAK_SIGMA);
        int integratedSigmaAnomalyCount = countAnomaliesOfType(anomalies, AnomalyType.INTEGRATED_SIGMA);
        int otherAnomalyCount = Math.max(0, anomalyCount - peakSigmaAnomalyCount - integratedSigmaAnomalyCount);
        int unclassifiedTransientCount = countTransientDetections(unclassifiedTransients);

        return new DetectionReportSummary(
                slowMoverCandidateCount,
                localRescueCandidateCount,
                localActivityClusterCount,
                singleStreakCount,
                streakTrackCount,
                movingTargetCount,
                confirmedLinkedTrackCount,
                tooFewFrames,
                returnedTrackCount,
                masterStarCount,
                masterMapObjectCount,
                anomalyCount,
                peakSigmaAnomalyCount,
                integratedSigmaAnomalyCount,
                otherAnomalyCount,
                unclassifiedTransientCount
        );
    }

    private static int countTransientDetections(List<List<DetectedObject>> transientsPerFrame) {
        if (transientsPerFrame == null) {
            return 0;
        }
        int total = 0;
        for (List<DetectedObject> frameTransients : transientsPerFrame) {
            if (frameTransients != null) {
                total += frameTransients.size();
            }
        }
        return total;
    }

    /** Distinguishes populated slow-mover diagnostics from the engine's empty result. */
    private static boolean hasMeaningfulSlowMoverTelemetry(SlowMoverSummaryTelemetry telemetry) {
        if (telemetry == null) {
            return false;
        }
        return telemetry.rawCandidatesExtracted > 0
                || telemetry.evaluatedAgainstMedianMask > 0
                || telemetry.candidatesDetected > 0
                || telemetry.rejectedLowMedianSupport > 0
                || telemetry.rejectedHighMedianSupport > 0
                || telemetry.rejectedBelowMinPixels > 0
                || telemetry.rejectedBelowMinAxisRatio > 0
                || telemetry.rejectedAboveMaxAxisRatio > 0
                || telemetry.rejectedLowFillFactor > 0
                || telemetry.evaluatedAgainstFrames > 0
                || telemetry.frameEvidenceUnavailable > 0
                || telemetry.rejectedLowFrameSupport > 0
                || telemetry.rejectedHighStationaryLikelihood > 0
                || telemetry.minAxisRatioThreshold > 0.0
                || telemetry.minFrameSupportThreshold > 0.0
                || telemetry.maxStationaryLikelihoodThreshold > 0.0;
    }

    /** The frames a faint-mover search searched (indices into the run's frames); empty when it did not run or skipped. */
    private static List<Integer> searchedFrames(io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry telemetry, int frames) {
        return telemetry == null || telemetry.skippedReason != null ? List.of()
                : telemetry.searchedFrameIndices.stream().filter(i -> i >= 0 && i < frames).toList();
    }

    /** The telemetry of the search that found {@code entry}. */
    io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry faintMoverTelemetry(FaintMoverPresentation.Entry entry) {
        if (pipelineTelemetry == null) return null;
        return entry.isTrailed() && pipelineTelemetry.trailedFaintMoverSearchTelemetry != null
                ? pipelineTelemetry.trailedFaintMoverSearchTelemetry : pipelineTelemetry.faintMoverSearchTelemetry;
    }
}
