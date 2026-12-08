/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.fits;

import java.util.List;
import java.util.RandomAccess;

/**
 * Marker interface for an immutable, random-access {@code List<short[][]>} backed by an on-demand frame store.
 * Request and execution containers retain a {@code LazyFrameList} by reference rather than copying it into an
 * {@code ArrayList}, avoiding eager reload of rejected or evicted FITS frames.
 */
public interface LazyFrameList extends List<short[][]>, RandomAccess {
}
