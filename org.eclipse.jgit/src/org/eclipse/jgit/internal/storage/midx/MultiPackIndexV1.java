/*
 * Copyright (C) 2024, GerritForge Inc. and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.midx;

import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.internal.storage.midx.MultiPackIndexLoader.MultiPackIndexFormatException;
import org.eclipse.jgit.lib.AbbreviatedObjectId;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.MutableObjectId;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.util.NB;

/**
 * Support for the MultiPackIndex v1 format.
 *
 * @see MultiPackIndex
 */
class MultiPackIndexV1 implements MultiPackIndex {

	private final OidLookup idx;

	private final String[] packNames;

	private final OffsetLookup offsets;

	private final ReverseIndex ridx;

	private final byte[] checksum;

	MultiPackIndexV1(int hashLength, @NonNull int[] fanoutTable,
			@NonNull byte[][] oidBuckets, String[] packNames,
			byte[] bitmappedPackfiles, byte[] objectOffsets,
			byte[] largeObjectOffsets, byte[] bitmapPackOrder,
			byte[] checksum) {
		this.idx = new OidLookup(hashLength, fanoutTable, oidBuckets);
		this.offsets = new OffsetLookup(objectOffsets, largeObjectOffsets);
		this.packNames = packNames;
		this.ridx = new ReverseIndex(bitmapPackOrder, idx, offsets,
				bitmappedPackfiles);
		this.checksum = checksum;
	}

	@Override
	public String[] getPackNames() {
		return packNames;
	}

	@Override
	public boolean hasObject(AnyObjectId oid) {
		return idx.findMultiPackIndexPosition(oid) != -1;
	}

	@Override
	public int findPosition(AnyObjectId oid) {
		return idx.findMultiPackIndexPosition(oid);
	}

	@Override
	public int findBitmapPosition(PackOffset po) {
		return ridx.findBitmapPosition(po.getPackId(), po.getOffset());
	}

	@Override
	public int findBitmapPosition(AnyObjectId oid) {
		int pos = idx.findMultiPackIndexPosition(oid);
		if (pos < 0) {
			return -1;
		}
		return ridx.findBitmapPosition(offsets.getPackId(pos),
				offsets.getOffset(pos));
	}

	@Override
	public int getMidxPosition(int bitmapPosition) {
		return ridx.getMidxPosition(bitmapPosition);
	}

	@Override
	public ObjectId getObjectAtBitmapPosition(int bitmapPosition) {
		return ridx.getObjectId(bitmapPosition);
	}

	@Override
	public ObjectId getObjectAt(int position) {
		return idx.getObjectAt(position);
	}

	@Override
	public int getPackId(int position) {
		return offsets.getPackId(position);
	}

	@Override
	public long getOffset(int position) {
		return offsets.getOffset(position);
	}

	@Override
	public int getObjectCount() {
		return idx.getObjectCount();
	}

	@Override
	public void resolve(Set<ObjectId> matches, AbbreviatedObjectId id,
			int matchLimit) {
		idx.resolve(matches, id, matchLimit);
	}

	@Override
	public byte[] getChecksum() {
		return checksum;
	}

	@Override
	public long getMemorySize() {
		int packNamesSize = Arrays.stream(packNames)
				.mapToInt(s -> s.getBytes(StandardCharsets.UTF_8).length).sum();
		return packNamesSize + ridx.getMemorySize() + idx.getMemorySize()
				+ offsets.getMemorySize() + checksum.length;
	}

	@Override
	public String toString() {
		return "MultiPackIndexV1 {idx=" + idx + ", packfileNames=" //$NON-NLS-1$ //$NON-NLS-2$
				+ Arrays.toString(packNames) + ", ridx=" //$NON-NLS-1$
				+ ridx + ", objectOffsets=" //$NON-NLS-1$
				+ offsets + '}';
	}

	@Override
	public MidxIterator iterator() {
		return new LocalMidxIterator(this);
	}

	private static int byteArrayLengh(byte[] array) {
		return array == null ? 0 : array.length;
	}

	/**
	 * Wraps the small and large offset chunks (if exists), to lookup offsets.
	 */
	private static class OffsetLookup {
		private static final int OBJECT_OFFSETS_DATA_WIDTH = 8;

		private static final int BIT_31_ON = 0x80000000;

		private static final int TOGGLE_BIT_31 = 0x7fff_ffff;

		private final byte[] offsets;

		private final byte[] largeOffsets;

		/**
		 * Initialize the ObjectOffsets.
		 *
		 * @param offsets
		 *            content of ObjectOffset Chunk.
		 * @param largeOffsets
		 *            content of largo offsets chunks (can be null).
		 */
		OffsetLookup(@NonNull byte[] offsets, byte[] largeOffsets) {
			this.offsets = offsets;
			this.largeOffsets = largeOffsets;
		}

		int getPackId(int position) {
			int offsetInChunk = position * OBJECT_OFFSETS_DATA_WIDTH;
			return NB.decodeInt32(offsets, offsetInChunk);
		}

		long getOffset(int position) {
			int offsetInChunk = position * OBJECT_OFFSETS_DATA_WIDTH;
			int offset = NB.decodeInt32(offsets, offsetInChunk + 4);
			if ((offset & BIT_31_ON) != 0) {
				if (largeOffsets == null) {
					return NB.decodeUInt32(offsets, offsetInChunk + 4);
				}
				int bigOffsetPos = (offset & TOGGLE_BIT_31);
				return NB.decodeInt64(largeOffsets, bigOffsetPos * 8);
			}
			return offset;
		}

		/**
		 * Get the metadata of a commit。
		 *
		 * @param position
		 *            the position in the multi-pack-index of the object.
		 * @param result
		 *            an instance of PackOffset to populate with the result.
		 */
		void getObjectOffset(int position, PackOffset result) {
			result.setValues(getPackId(position), getOffset(position));
		}

		long getMemorySize() {
			return (long) byteArrayLengh(offsets)
					+ byteArrayLengh(largeOffsets);
		}
	}

	static final byte[] EMPTY_BUCKET = new byte[0];

	static int[] parseFanoutTable(@NonNull byte[] oidFanout)
			throws MultiPackIndexFormatException {
		if (oidFanout.length != OidLookup.FANOUT * 4) {
			throw new MultiPackIndexFormatException(
					MessageFormat.format(JGitText.get().expectedGot,
							OidLookup.FANOUT * 4, oidFanout.length));
		}
		int[] table = new int[OidLookup.FANOUT];
		int prev = 0;
		for (int k = 0; k < table.length; k++) {
			long uint32 = NB.decodeUInt32(oidFanout, k * 4);
			if (uint32 > Integer.MAX_VALUE) {
				throw new MultiPackIndexFormatException(
						JGitText.get().multiPackIndexFileIsTooLargeForJgit);
			}
			int val = (int) uint32;
			if (val < prev) {
				throw new MultiPackIndexFormatException(MessageFormat
						.format(JGitText.get().expectedGot, prev, val));
			}
			table[k] = val;
			prev = val;
		}
		return table;
	}

	/**
	 * Combines the fanout and oid list chunks, to lookup Oids with an efficient
	 * binary search. OIDs are partitioned into 256 buckets by their first byte
	 * to support more than {@code Integer.MAX_VALUE / hashLength} objects
	 * without overflowing a single {@code byte[]} array.
	 */
	private static class OidLookup {

		static final int FANOUT = 256;

		private final int hashLength;

		private final int[] fanoutTable;

		private final byte[][] oidBuckets;

		OidLookup(int hashLength, @NonNull int[] fanoutTable,
				@NonNull byte[][] oidBuckets) {
			this.hashLength = hashLength;
			this.fanoutTable = fanoutTable;
			this.oidBuckets = oidBuckets;
		}

		/**
		 * Find the position in the MultiPackIndex file of the specified id.
		 *
		 * @param id
		 *            the id for which the multi-pack-index position will be
		 *            found.
		 * @return the MultiPackIndex position or -1 if the object was not
		 *         found.
		 */
		int findMultiPackIndexPosition(AnyObjectId id) {
			int levelOne = id.getFirstByte();
			int bucketStart = levelOne == 0 ? 0 : fanoutTable[levelOne - 1];
			int count = fanoutTable[levelOne] - bucketStart;
			byte[] bucket = oidBuckets[levelOne];
			int low = 0;
			int high = count;
			while (low < high) {
				int mid = (low + high) >>> 1;
				int cmp = id.compareTo(bucket, hashLength * mid);
				if (cmp < 0) {
					high = mid;
				} else if (cmp == 0) {
					return bucketStart + mid;
				} else {
					low = mid + 1;
				}
			}
			return -1;
		}

		private int findBucket(int midxPosition) {
			if (midxPosition < 0 || midxPosition >= getObjectCount()) {
				throw new IndexOutOfBoundsException(midxPosition);
			}
			int low = 0;
			int high = FANOUT - 1;
			while (low < high) {
				int mid = (low + high) >>> 1;
				if (midxPosition < fanoutTable[mid]) {
					high = mid;
				} else {
					low = mid + 1;
				}
			}
			return low;
		}

		ObjectId getObjectAt(int midxPosition) {
			int b = findBucket(midxPosition);
			int bucketStart = b == 0 ? 0 : fanoutTable[b - 1];
			return ObjectId.fromRaw(oidBuckets[b],
					(midxPosition - bucketStart) * hashLength);
		}

		void resolve(Set<ObjectId> matches, AbbreviatedObjectId id,
				int matchLimit) {
			if (matches.size() >= matchLimit) {
				return;
			}

			if (getObjectCount() == 0) {
				return;
			}

			int levelOne = id.getFirstByte();
			int bucketStart = levelOne == 0 ? 0 : fanoutTable[levelOne - 1];
			int count = fanoutTable[levelOne] - bucketStart;
			if (count == 0) {
				return;
			}
			byte[] bucket = oidBuckets[levelOne];

			int low = 0;
			int high = count;
			int p = -1;
			boolean found = false;
			while (low < high) {
				p = (low + high) >>> 1;
				int cmp = id.prefixCompare(bucket, p * hashLength);
				if (cmp < 0) {
					high = p;
				} else if (cmp == 0) {
					found = true;
					break;
				} else {
					low = p + 1;
				}
			}

			if (!found) {
				return;
			}

			// Got a match.
			// We may have landed in the middle of the matches. Move
			// backwards to the start of matches, then walk forwards.
			while (0 < p
					&& id.prefixCompare(bucket, (p - 1) * hashLength) == 0) {
				p--;
			}

			while (p < count && id.prefixCompare(bucket, p * hashLength) == 0
					&& matches.size() < matchLimit) {
				matches.add(ObjectId.fromRaw(bucket, p * hashLength));
				p++;
			}
		}

		long getMemorySize() {
			long oidBytes = 0;
			for (byte[] bucket : oidBuckets) {
				oidBytes += byteArrayLengh(bucket);
			}
			return 4L + oidBytes + (FANOUT * 4L);
		}

		int getObjectCount() {
			return fanoutTable[FANOUT - 1];
		}

		void readOidAt(int position, MutableObjectId output) {
			int b = findBucket(position);
			int bucketStart = b == 0 ? 0 : fanoutTable[b - 1];
			output.fromRaw(oidBuckets[b],
					(position - bucketStart) * hashLength);
		}
	}

	/**
	 * Iterates over a single midx
	 */
	private static class LocalMidxIterator implements MidxIterator {

		private final MultiPackIndexV1 midx;

		private int position;

		private final MutableEntry entry;

		/**
		 * Iterator over a single idx (ignoring the bse)
		 *
		 * @param midx
		 *            the midx to iterate
		 */
		LocalMidxIterator(MultiPackIndexV1 midx) {
			this.midx = midx;
			this.entry = new MutableEntry();
		}

		@Override
		public boolean hasNext() {
			return position < midx.idx.getObjectCount();
		}

		@Override
		public MutableEntry next() {
			MutableEntry current = peek();
			position++;
			return current;
		}

		@Override
		public MutableEntry peek() {
			midx.idx.readOidAt(position, entry.oid);
			midx.offsets.getObjectOffset(position, entry.packOffset);
			return entry;
		}

		@Override
		public List<String> getPackNames() {
			return Arrays.asList(midx.getPackNames());
		}

		@Override
		public void reset() {
			position = 0;
		}
	}

	private static class ReverseIndex {
		private final byte[] bitmappedPackfiles;

		private final byte[] bitmapPackOrder;

		private final OffsetLookup offsets;

		private final OidLookup oids;

		ReverseIndex(byte[] bitmapPackOrder, OidLookup oids,
				OffsetLookup offsets, byte[] bitmappedPackfiles) {
			this.bitmappedPackfiles = bitmappedPackfiles;
			this.bitmapPackOrder = bitmapPackOrder;
			this.oids = oids;
			this.offsets = offsets;
		}

		public int findBitmapPosition(int packId, long offset) {
			if (bitmapPackOrder == null || bitmappedPackfiles == null) {
				return -1;
			}
			if (packId < 0 || (packId * 8) + 8 > bitmappedPackfiles.length) {
				return -1;
			}

			/*
			 * Bitmapped Packfiles (ID: {'B', 'T', 'M', 'P'}) Stores a table of
			 * two 4-byte unsigned integers in network order. Each table entry
			 * corresponds to a single pack (in the order that they appear above
			 * in the `PNAM` chunk). The values for each table entry are as
			 * follows: - The first bit position (in pseudo-pack order, see
			 * below) to contain an object from that pack. - The number of bits
			 * whose objects are selected from that pack.
			 */
			int packStartBit = NB.decodeInt32(bitmappedPackfiles, packId * 8);
			int packBitLength = NB.decodeInt32(bitmappedPackfiles,
					(packId * 8) + 4);
			return binarySearch(packStartBit, packStartBit + packBitLength,
					offset);
		}

		private int binarySearch(int start, int end, long offset) {
			int low = start;
			int high = end;
			while (low < high) {
				int mid = (low + high) >>> 1;
				int midxPosition = NB.decodeInt32(bitmapPackOrder, mid * 4);
				long midOffset = offsets.getOffset(midxPosition);
				int cmp = Long.compare(offset, midOffset);
				if (cmp < 0) {
					high = mid;
				} else if (cmp == 0) {
					return mid;
				} else {
					low = mid + 1;
				}
			}
			return -1;
		}

		public int getMidxPosition(int bitmapPosition) {
			if (bitmapPackOrder == null) {
				return -1;
			}
			return NB.decodeInt32(bitmapPackOrder, bitmapPosition * 4);
		}

		public ObjectId getObjectId(int bitmapPosition) {
			int midxPosition = getMidxPosition(bitmapPosition);
			if (midxPosition < 0) {
				return null;
			}
			return oids.getObjectAt(midxPosition);
		}

		public long getMemorySize() {
			return (long) byteArrayLengh(bitmapPackOrder)
					+ byteArrayLengh(bitmappedPackfiles);
		}
	}
}
