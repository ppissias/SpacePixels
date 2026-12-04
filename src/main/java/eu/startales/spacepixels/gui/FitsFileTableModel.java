/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.detection.QualityControlSnapshot;
import io.github.ppissias.jtransient.engine.FrameQualityResult;

import javax.swing.table.AbstractTableModel;

/** Imported metadata with an optional detached quality readout; row order and input membership never change. */
public class FitsFileTableModel extends AbstractTableModel {

    /** Whether the frame takes part: unticked, the user left it out of quality control, detection and Auto-Tune. */
    public static final int COL_USE = 0;
    /** The frame's number, as the viewers and the reports count it. */
    public static final int COL_NUMBER = 1;
    public static final int COL_FILENAME = 2;
    public static final int COL_COLOR = 3;
    public static final int COL_WIDTH = 4;
    public static final int COL_HEIGHT = 5;
    public static final int COL_DATE = 6;
    public static final int COL_EXPOSURE = 7;
    public static final int COL_LOCATION = 8;
    public static final int COL_EARTH = 9;
    public static final int COL_SOLVED = 10;
    public static final int COL_QUALITY = 11;
    public static final int COL_FWHM = 12;
    public static final int COL_STARS = 13;
    public static final int COL_ELONGATION = 14;
    public static final int COL_QUALITY_REASON = 15;

    /** Applies the user's change of the Use column: these file names excluded, or included again. */
    @FunctionalInterface
    public interface ExclusionEditor {
        void setExcluded(java.util.List<String> fileNames, boolean excluded);
    }

    private eu.startales.spacepixels.detection.FrameExclusions exclusions =
            eu.startales.spacepixels.detection.FrameExclusions.none();
    private ExclusionEditor exclusionEditor;
    private boolean exclusionsEditable = true;
    private QualityControlSnapshot quality;
    private String activeSettingsKey;
    private boolean qualityCurrent;

    private final FitsFileInformation[] fitsfiles;

    // Formatted with nice capitalization
    private final String[] columns = {"Use", "#", "Filename", "Mono/Color", "Width", "Height", "Time (UTC)", "Exposure", "Location", "Loc Link", "Solved",
            "Quality", "FWHM (px)", "Stars", "Elongation", "QC reason"};

    public FitsFileTableModel(FitsFileInformation[] fitsfiles) {
        this.fitsfiles = fitsfiles == null ? new FitsFileInformation[0] : fitsfiles.clone();
    }

    /** Shows these exclusions in the Use column. EDT. */
    public void showExclusions(eu.startales.spacepixels.detection.FrameExclusions excluded) {
        exclusions = excluded == null ? eu.startales.spacepixels.detection.FrameExclusions.none() : excluded;
        fireTableRowsUpdated(0, Math.max(0, getRowCount() - 1));
    }

    /** Where a click on the Use column goes; null leaves the column read-only. EDT. */
    public void setExclusionEditor(ExclusionEditor editor) {
        exclusionEditor = editor;
    }

    /** Whether the Use column can be changed now (not while a job works on the frames). EDT. */
    public void setExclusionsEditable(boolean editable) {
        exclusionsEditable = editable;
    }

    /** Whether the frame of this row is excluded. */
    public boolean isExcluded(int modelRow) {
        return exclusions.isExcluded(getFitsFileAt(modelRow));
    }

    /** The exclusions the Use column shows. */
    public eu.startales.spacepixels.detection.FrameExclusions exclusions() {
        return exclusions;
    }

    /** Installs a complete immutable snapshot on the EDT; preserves selection, all rows and their order. */
    public void showQuality(QualityControlSnapshot snapshot, String settingsKey) {
        quality = snapshot;
        activeSettingsKey = settingsKey;
        qualityCurrent = quality != null && quality.isCurrent(fitsfiles, activeSettingsKey);
        fireTableRowsUpdated(0, Math.max(0, getRowCount() - 1));
    }

    /** Marks old results stale when detection settings change; returning to the captured profile restores currency. */
    public void activeSettingsChanged(String settingsKey) {
        if (java.util.Objects.equals(activeSettingsKey, settingsKey)) return;
        activeSettingsKey = settingsKey;
        qualityCurrent = quality != null && quality.isCurrent(fitsfiles, activeSettingsKey);
        if (quality != null) fireTableRowsUpdated(0, Math.max(0, getRowCount() - 1));
    }

    /** Whether the complete captured cohort and settings still agree with the table. No disk reads. */
    public boolean isQualityCurrent() {
        return qualityCurrent;
    }

    /** Last completed result, including its thresholds, even when visibly stale. */
    public QualityControlSnapshot quality() { return quality; }

    /** The original file's measured quality; null for unmeasured or changed identities. */
    public FrameQualityResult.Frame qualityAt(int modelRow) {
        return quality == null ? null : quality.frame(getFitsFileAt(modelRow));
    }

    /** Finite quality scalars in fixed units; unavailable evidence is explicit. */
    private static String measured(double value, boolean available) {
        return available && Double.isFinite(value) ? String.format(java.util.Locale.US, "%.2f", value) : "Unavailable";
    }

    // --- 2. NEW EXPLICIT GETTER ---
    // This entirely replaces the need for the hidden column 6
    public FitsFileInformation getFitsFileAt(int rowIndex) {
        if (rowIndex >= 0 && rowIndex < fitsfiles.length) {
            return fitsfiles[rowIndex];
        }
        return null;
    }

    @Override
    public int getColumnCount() {
        return columns.length;
    }

    @Override
    public int getRowCount() {
        return fitsfiles.length;
    }

    @Override
    public String getColumnName(int col) {
        return columns[col];
    }

    /** The row that shows this file object, or -1 when the table shows other files. */
    public int rowOf(FitsFileInformation file) {
        if (file == null) {
            return -1;
        }
        for (int row = 0; row < fitsfiles.length; row++) {
            if (fitsfiles[row] == file) {
                return row;
            }
        }
        for (int row = 0; row < fitsfiles.length; row++) {
            if (fitsfiles[row] != null && fitsfiles[row].getFilePath() != null
                    && fitsfiles[row].getFilePath().equals(file.getFilePath())) {
                return row;
            }
        }
        return -1;
    }

    /** Replaces the row of {@code previous} with {@code updated} and notifies listeners, returning the updated row or -1. */
    public int replaceFile(FitsFileInformation previous, FitsFileInformation updated) {
        int row = rowOf(previous);
        if (row >= 0) {
            fitsfiles[row] = updated;
            qualityCurrent = quality != null && quality.isCurrent(fitsfiles, activeSettingsKey);
            fireTableRowsUpdated(row, row);
        }
        return row;
    }

    public void refreshRow(int rowIndex) {
        if (rowIndex >= 0 && rowIndex < fitsfiles.length) {
            fireTableRowsUpdated(rowIndex, rowIndex);
        }
    }

    @Override
    public Object getValueAt(int row, int col) {
        if (row < 0 || row >= fitsfiles.length) return null;

        FitsFileInformation file = fitsfiles[row];
        if (col == COL_USE) return !exclusions.isExcluded(file);
        if (col >= COL_QUALITY) {
            var metric = qualityAt(row);
            if (metric == null) return "";
            return switch (col) {
                case COL_QUALITY -> (isQualityCurrent() ? "" : "Stale · ") + (metric.excluded() ? "Excluded"
                        : metric.rejected() ? "Would reject" : metric.unevenSky() ? "Would keep · uneven sky" : "Would keep");
                case COL_FWHM -> measured(metric.medianFwhm(), metric.fwhmStarCount() > 0);
                case COL_STARS -> Integer.toString(metric.starCount());
                case COL_ELONGATION -> measured(metric.medianElongation(), metric.usableShapeStarCount() > 0);
                case COL_QUALITY_REASON -> metric.reason();
                default -> "";
            };
        }

        switch (col) {
            case COL_NUMBER:
                return String.valueOf(row + 1);

            case COL_FILENAME:
                return file.getFileName();

            case COL_COLOR:
                return file.isMonochrome() ? "Monochrome" : "Color";

            case COL_WIDTH:
                return String.valueOf(file.getSizeWidth());

            case COL_HEIGHT:
                return String.valueOf(file.getSizeHeight());

            case COL_DATE:
                return file.getObservationDate();

            case COL_EXPOSURE:
                return file.getExposure();

            case COL_LOCATION:
                return file.getLocation();

            case COL_EARTH:
                return file.hasGoogleEarthLocation() ? "<html><u>Open</u></html>" : "";

            case COL_SOLVED:
                return file.isWcsSolved() ? "Yes" : "No";

            default:
                return "";
        }
    }

    @Override
    public Class<?> getColumnClass(int col) {
        return col == COL_USE ? Boolean.class : Object.class;
    }

    @Override
    public boolean isCellEditable(int row, int col) {
        return col == COL_USE && exclusionEditor != null && exclusionsEditable;
    }

    /** A tick in the Use column includes the frame again; clearing it excludes the frame. */
    @Override
    public void setValueAt(Object value, int row, int col) {
        if (col != COL_USE || exclusionEditor == null || !(value instanceof Boolean use)) return;
        FitsFileInformation file = getFitsFileAt(row);
        if (file == null || file.getFilePath() == null) return;
        exclusionEditor.setExcluded(java.util.List.of(new java.io.File(file.getFilePath()).getName()), !use);
    }
}
