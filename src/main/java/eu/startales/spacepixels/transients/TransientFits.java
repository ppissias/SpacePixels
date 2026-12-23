/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.fits.FitsPixelConverter;
import eu.startales.spacepixels.fits.ImageScaling;
import nom.tam.fits.Fits;
import nom.tam.fits.Header;
import nom.tam.fits.ImageHDU;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.CancellationException;

/** Reads original FITS exposures at camera resolution, with one linear scale for the selected night. */
final class TransientFits {
    private static final Set<String> EXTENSIONS = Set.of("fit", "fits", "fts");

    private TransientFits() { }

    static boolean supports(String extension) {
        return EXTENSIONS.contains(extension);
    }

    /** Header-only probe. The GUI must not read the pixel arrays when the selected folder changes. */
    static TransientFrameInfo probe(File file) throws IOException {
        try (Fits fits = new Fits(file)) {
            Header header = image(fits, file).getHeader();
            var cards = FitsInput.headerMap(header);
            if (fits.getNumberOfHDUs() > 1) {
                FitsInput.headerMap(fits.getHDU(0).getHeader()).forEach(cards::putIfAbsent);
            }
            int width = header.getIntValue("NAXIS1"), height = header.getIntValue("NAXIS2");
            var metadata = new FitsFileInformation(file.getPath(), file.getName(), header.getIntValue("NAXIS3", 1) == 1,
                    width, height, cards);
            long time = metadata.getObservationTimestamp();
            long exposure = metadata.getExposureDurationMillis();
            boolean recorded = time > 0;
            String source = metadata.getRawObservationDateHeader() == null ? "FITS observation time" : "FITS DATE-OBS";
            return new TransientFrameInfo(0, file, "FITS", width, height, recorded ? time : file.lastModified(),
                    recorded, recorded ? source : "file modification time", exposure > 0 ? exposure : -1,
                    exposure > 0 ? (cards.containsKey("EXPTIME") ? "FITS EXPTIME" : "FITS EXPOSURE") : null);
        } catch (RuntimeException failure) {
            throw new IOException("Unreadable FITS header in " + file.getName(), failure);
        }
    }

    private static ImageHDU image(Fits fits, File file) throws IOException {
        if (FitsInput.getImageHDU(fits) instanceof ImageHDU image) {
            Header h = image.getHeader();
            int axes = h.getIntValue("NAXIS"), planes = h.getIntValue("NAXIS3", 1);
            int bits = h.getIntValue("BITPIX");
            if ((axes == 2 || axes == 3 && (planes == 1 || planes == 3))
                    && h.getIntValue("NAXIS1") > 0 && h.getIntValue("NAXIS2") > 0
                    && (bits == 16 || bits == 32 || bits == -32 || bits == -64)) return image;
        }
        throw new IOException("Expected a monochrome or RGB FITS image in " + file.getName());
    }

    /** Physical input in ADU, or normalized floats. The camera detector compares signed shorts and sky ratios. */
    record Scale(double multiplier, double offset, boolean normalizedFloats) {
        Scale {
            if (!(multiplier > 0 && multiplier <= 1) || !(offset >= 0) || !Double.isFinite(offset)) {
                throw new IllegalArgumentException("Invalid fixed-camera FITS scale.");
            }
        }
    }

    /** Scan only selected files. Never stretch frames independently or feed unsigned storage bits to the detector. */
    static Scale plan(TransientInventory inventory, TransientProgress progress) throws IOException {
        progress.begin(TransientProgress.Stage.DECODE);
        ImageScaling.Scan scan = new ImageScaling.Scan();
        int count = inventory.frames.size();
        for (var frame : inventory.frames) {
            scan(scan, frame.file);
            progress.step(frame.index + 1, count);
            if (frame.index == 0 || (frame.index + 1) % 25 == 0 || frame.index + 1 == count) {
                progress.accept("Measuring FITS intensity range " + (frame.index + 1) + "/" + count);
            }
        }
        return scale(scan);
    }

    private static Scale scale(ImageScaling.Scan scan) throws IOException {
        var plan = ImageScaling.plan(scan.summary(), true, ImageScaling.policy(ImageScaling.OutlierHandling.PRESERVE_ALL));
        double span = (plan.maximum() - plan.minimum()) * ImageScaling.FULL_SCALE;
        double multiplier = span > Short.MAX_VALUE ? Short.MAX_VALUE / span : 1;
        if (!(multiplier > 0)) throw new IOException("FITS intensity range cannot be represented.");
        return new Scale(multiplier, plan.addedOffset(), !plan.summary().floatsInAdu());
    }

    private static void scan(ImageScaling.Scan scan, File file) throws IOException {
        try (Fits fits = new Fits(file)) {
            var hdu = image(fits, file);
            scan.add(file.getName(), FitsPixelConverter.pixels(hdu.getKernel(), hdu.getHeader()),
                    Thread.currentThread()::isInterrupted);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            throw new IOException("Cannot scan FITS pixels in " + file.getName(), failure);
        }
    }

    /** A single preview can choose a local display range. Analysis and report reads use the stored sequence scale. */
    static short[][] read(File file, Scale scale) throws IOException {
        try (Fits fits = new Fits(file)) {
            var hdu = image(fits, file);
            var pixels = FitsPixelConverter.pixels(hdu.getKernel(), hdu.getHeader());
            if (scale == null) {
                ImageScaling.Scan scan = new ImageScaling.Scan();
                scan.add(file.getName(), pixels, Thread.currentThread()::isInterrupted);
                scale = scale(scan);
            }
            double unit = pixels.floatingPoint() && scale.normalizedFloats ? ImageScaling.FULL_SCALE : 1;
            short[][] rows = FitsPixelConverter.to16BitMonochrome(pixels, scale.multiplier * unit,
                    scale.offset / unit, Thread.currentThread()::isInterrupted);
            // Undo the normal pipeline's FITS BZERO storage convention. The detector reads the shorts directly.
            for (short[] row : rows) for (int x = 0; x < row.length; x++) {
                if (row[x] >= 0) throw new IOException("FITS value exceeds the planned range in " + file.getName());
                row[x] = (short) (row[x] - Short.MIN_VALUE);
            }
            if (!"TOP-DOWN".equalsIgnoreCase(hdu.getHeader().getStringValue("ROWORDER"))) {
                Collections.reverse(Arrays.asList(rows));
            }
            return rows;
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            throw new IOException("Cannot read FITS pixels in " + file.getName(), failure);
        }
    }
}
