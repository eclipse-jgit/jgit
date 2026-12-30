/*
 * Copyright (C) 2013, Google Inc. and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.file;

import java.util.Collections;
import java.util.Iterator;
import java.util.NoSuchElementException;

import org.eclipse.jgit.internal.storage.file.BasePackBitmapIndex.StoredBitmap;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.BitmapIndex;
import org.eclipse.jgit.lib.ObjectId;

import com.googlecode.javaewah.EWAHCompressedBitmap;
import com.googlecode.javaewah.IntIterator;
import com.googlecode.javaewah.IteratingRLW;

/**
 * A PackBitmapIndex that remaps the bitmaps in the previous index to the
 * positions in the new pack index. Note, unlike typical PackBitmapIndex
 * implementations this implementation is not thread safe, as it is intended to
 * be used with a PackBitmapIndexBuilder, which is also not thread safe.
 */
public class PackBitmapIndexRemapper
		implements PackBitmapIndex, Iterable<PackBitmapIndexRemapper.Entry> {

	private final BasePackBitmapIndex oldPackIndex;
	final PackBitmapIndex newPackIndex;
	private final BitSet inflated;
	private final int[] prevToNewMapping;

	private final int matchingPrefixLen;

	/**
	 * A PackBitmapIndex that maps the positions in the prevBitmapIndex to the
	 * ones in the newIndex.
	 *
	 * @param prevBitmapIndex
	 *            the bitmap index with the old mapping.
	 * @param newIndex
	 *            the bitmap index with the new mapping.
	 * @return a bitmap index that attempts to do the mapping between the two.
	 */
	public static PackBitmapIndexRemapper newPackBitmapIndex(
			BitmapIndex prevBitmapIndex, PackBitmapIndex newIndex) {
		if (!(prevBitmapIndex instanceof BitmapIndexImpl))
			return new PackBitmapIndexRemapper(newIndex);

		PackBitmapIndex prevIndex = ((BitmapIndexImpl) prevBitmapIndex)
				.getPackBitmapIndex();
		if (!(prevIndex instanceof BasePackBitmapIndex))
			return new PackBitmapIndexRemapper(newIndex);

		return new PackBitmapIndexRemapper(
				(BasePackBitmapIndex) prevIndex, newIndex);
	}

	private PackBitmapIndexRemapper(PackBitmapIndex newPackIndex) {
		this.oldPackIndex = null;
		this.newPackIndex = newPackIndex;
		this.inflated = null;
		this.prevToNewMapping = null;
		this.matchingPrefixLen = 0;
	}

	private PackBitmapIndexRemapper(
			BasePackBitmapIndex oldPackIndex, PackBitmapIndex newPackIndex) {
		this.oldPackIndex = oldPackIndex;
		this.newPackIndex = newPackIndex;

		int oldCount = oldPackIndex.getObjectCount();
		int newCount = newPackIndex.getObjectCount();
		int minCount = Math.min(oldCount, newCount);
		int prefix = 0;
		while (prefix < minCount
				&& oldPackIndex.getObject(prefix)
						.equals(newPackIndex.getObject(prefix))) {
			prefix++;
		}
		this.matchingPrefixLen = prefix;

		if (prefix == oldCount) {
			this.inflated = null;
			this.prevToNewMapping = null;
		} else {
			this.inflated = new BitSet(newCount);
			int[] tailMapping = new int[oldCount - prefix];
			for (int pos = prefix; pos < oldCount; pos++) {
				ObjectId obj = oldPackIndex.getObject(pos);
				tailMapping[pos - prefix] = pos < newCount
						&& obj.equals(newPackIndex.getObject(pos)) ? pos
								: newPackIndex.findPosition(obj);
			}
			this.prevToNewMapping = tailMapping;
		}
	}

	@Override
	public int findPosition(AnyObjectId objectId) {
		return newPackIndex.findPosition(objectId);
	}

	@Override
	public ObjectId getObject(int position) throws IllegalArgumentException {
		return newPackIndex.getObject(position);
	}

	@Override
	public int getObjectCount() {
		return newPackIndex.getObjectCount();
	}

	@Override
	public int getBaseBitmapCount() {
		return newPackIndex.getBaseBitmapCount();
	}

	@Override
	public long getBaseBitmapSizeInBytes() {
		return newPackIndex.getBaseBitmapSizeInBytes();
	}

	@Override
	public int getXorBitmapCount() {
		return newPackIndex.getXorBitmapCount();
	}

	@Override
	public long getXorBitmapSizeInBytes() {
		return newPackIndex.getXorBitmapSizeInBytes();
	}

	@Override
	public EWAHCompressedBitmap ofObjectType(
			EWAHCompressedBitmap bitmap, int type) {
		return newPackIndex.ofObjectType(bitmap, type);
	}

	@Override
	public Iterator<Entry> iterator() {
		if (oldPackIndex == null)
			return Collections.<Entry> emptyList().iterator();

		final Iterator<StoredBitmap> it = oldPackIndex.getBitmaps().iterator();
		return new Iterator<>() {
			private Entry entry;

			@Override
			public boolean hasNext() {
				while (entry == null && it.hasNext()) {
					StoredBitmap sb = it.next();
					if (newPackIndex.findPosition(sb) != -1)
						entry = new Entry(sb, sb.getFlags());
				}
				return entry != null;
			}

			@Override
			public Entry next() {
				if (!hasNext())
					throw new NoSuchElementException();

				Entry res = entry;
				entry = null;
				return res;
			}

			@Override
			public void remove() {
				throw new UnsupportedOperationException();
			}
		};
	}

	@Override
	public EWAHCompressedBitmap getBitmap(AnyObjectId objectId) {
		EWAHCompressedBitmap bitmap = newPackIndex.getBitmap(objectId);
		if (bitmap != null || oldPackIndex == null)
			return bitmap;

		StoredBitmap oldBitmap = oldPackIndex.getBitmaps().get(objectId);
		if (oldBitmap == null)
			return null;

		if (newPackIndex.findPosition(objectId) == -1)
			return null;

		EWAHCompressedBitmap oldEWAHBitmap = oldBitmap
				.getBitmapWithoutCaching();
		if (oldEWAHBitmap.sizeInBits() > oldPackIndex.getObjectCount()) {
			throw new IllegalStateException(String.format(
					"Bitmap from old index has %d bits but index has only %d objects (new index has %d objects)", //$NON-NLS-1$
					oldEWAHBitmap.sizeInBits(),
					oldPackIndex.getObjectCount(),
					newPackIndex.getObjectCount()));
		}

		if (oldEWAHBitmap.sizeInBits() <= matchingPrefixLen
				|| (matchingPrefixLen > 0
						&& oldEWAHBitmap.sizeInBits() <= newPackIndex
								.getObjectCount()
						&& !hasBitAtOrAbove(oldEWAHBitmap,
								matchingPrefixLen))) {
			return oldEWAHBitmap;
		}

		inflated.clear();
		for (IntIterator i = oldEWAHBitmap.intIterator(); i.hasNext();) {
			int oldPos = i.next();
			int newPos = oldPos < matchingPrefixLen ? oldPos
					: prevToNewMapping[oldPos - matchingPrefixLen];
			inflated.set(newPos);
		}

		bitmap = inflated.toEWAHCompressedBitmap();
		bitmap.trim();
		return bitmap;
	}

	private static boolean hasBitAtOrAbove(EWAHCompressedBitmap bitmap,
			int threshold) {
		if (bitmap.sizeInBits() <= threshold) {
			return false;
		}
		int wordsToSkip = threshold / EWAHCompressedBitmap.WORD_IN_BITS;
		int bitOffset = threshold % EWAHCompressedBitmap.WORD_IN_BITS;
		IteratingRLW it = bitmap.getIteratingRLW();
		if (wordsToSkip > 0) {
			it.discardFirstWords(wordsToSkip);
		}
		if (it.size() == 0) {
			return false;
		}
		if (bitOffset > 0) {
			if (it.getRunningLength() > 0) {
				if (it.getRunningBit()) {
					return true;
				}
				it.discardFirstWords(1);
			} else {
				if ((it.getLiteralWordAt(0) >>> bitOffset) != 0) {
					return true;
				}
				it.discardFirstWords(1);
			}
		}
		while (it.size() > 0) {
			if (it.getRunningLength() > 0) {
				if (it.getRunningBit()) {
					return true;
				}
				it.discardRunningWords();
				continue;
			}
			int numLiterals = it.getNumberOfLiteralWords();
			for (int i = 0; i < numLiterals; i++) {
				if (it.getLiteralWordAt(i) != 0) {
					return true;
				}
			}
			it.discardLiteralWords(numLiterals);
		}
		return false;
	}

	/** An entry in the old PackBitmapIndex. */
	public static final class Entry extends ObjectId {
		private final int flags;

		Entry(AnyObjectId src, int flags) {
			super(src);
			this.flags = flags;
		}

		/**
		 * Get flags
		 *
		 * @return the flags associated with the bitmap.
		 */
		public int getFlags() {
			return flags;
		}
	}

	@Override
	public int getBitmapCount() {
		// The count is only useful for the end index, not the remapper.
		return 0;
	}
}
