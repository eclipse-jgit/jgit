/*
 * Copyright (C) 2026, Google LLC.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.storage.file;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jgit.internal.storage.file.BasePackBitmapIndex.StoredBitmap;
import org.eclipse.jgit.internal.storage.pack.ObjectToPack;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.Test;

import com.googlecode.javaewah.EWAHCompressedBitmap;

public class PackBitmapIndexRemapperTest {

	@Test
	public void fullPrefixMatch_reusesAsIsWithoutCaching() {
		List<ObjectToPack> oldObjs = buildObjects(10, 0);
		List<ObjectToPack> newObjs = buildObjects(15, 0);

		PackBitmapIndexBuilder oldIdx = new PackBitmapIndexBuilder(oldObjs);
		EWAHCompressedBitmap baseBitmap = EWAHCompressedBitmap.bitmapOf(0, 2,
				5);
		EWAHCompressedBitmap xorMask = EWAHCompressedBitmap.bitmapOf(2, 7);
		StoredBitmap baseStored = new StoredBitmap(oid(1), baseBitmap, null,
				PackBitmapIndex.FLAG_REUSE);
		StoredBitmap xorStored = new StoredBitmap(oid(2), xorMask, baseStored,
				PackBitmapIndex.FLAG_REUSE);
		oldIdx.getBitmaps().add(baseStored);
		oldIdx.getBitmaps().add(xorStored);

		PackBitmapIndexBuilder newIdx = new PackBitmapIndexBuilder(newObjs);
		PackBitmapIndexRemapper remapper = PackBitmapIndexRemapper
				.newPackBitmapIndex(new BitmapIndexImpl(oldIdx), newIdx);

		// Base bitmap returned as-is
		assertSame(baseBitmap, remapper.getBitmap(oid(1)));

		// XOR bitmap expanded without mutating/caching on oldIdx
		EWAHCompressedBitmap expectedXor = baseBitmap.xor(xorMask);
		assertEquals(expectedXor, remapper.getBitmap(oid(2)));
		assertFalse(xorStored.isBase());
	}

	@Test
	public void partialPrefixMatch_reusesPrefixBitmapsAndRemapsTailBitmaps() {
		// 70 objects in prefix (crosses 64-bit word boundary), 10 in tail.
		// In new index, prefix [0..69] stays identical, tail [70..79] reverses.
		int prefixLen = 70;
		int total = 80;
		List<ObjectToPack> oldObjs = new ArrayList<>();
		List<ObjectToPack> newObjs = new ArrayList<>();
		for (int i = 0; i < prefixLen; i++) {
			oldObjs.add(otp(i + 1, (i + 1) * 10L));
			newObjs.add(otp(i + 1, (i + 1) * 10L));
		}
		for (int i = prefixLen; i < total; i++) {
			oldObjs.add(otp(i + 1, (i + 1) * 10L));
			// Reverse offsets in tail
			int reversedOffset = (prefixLen + (total - 1 - i) + 1) * 10;
			newObjs.add(otp(i + 1, reversedOffset));
		}
		// Add extra objects at end of new index
		newObjs.add(otp(81, 1000L));
		newObjs.add(otp(82, 1010L));

		PackBitmapIndexBuilder oldIdx = new PackBitmapIndexBuilder(oldObjs);
		// Historical commit entirely within matching prefix [0..69]
		EWAHCompressedBitmap prefixOnly = EWAHCompressedBitmap.bitmapOf(0, 10,
				63, 64, 69);
		oldIdx.addBitmap(oid(1), prefixOnly, PackBitmapIndex.FLAG_REUSE);

		// Commit reaching into shifted tail [70..79]
		EWAHCompressedBitmap withTail = EWAHCompressedBitmap.bitmapOf(0, 69,
				70, 79);
		oldIdx.addBitmap(oid(2), withTail, PackBitmapIndex.FLAG_REUSE);

		// Historical commit XORed against tail commit (so expanded sizeInBits
		// exceeds prefixLen, though all set bits are < prefixLen)
		StoredBitmap tailStored = oldIdx.getBitmaps().get(oid(2));
		StoredBitmap xorPrefixStored = new StoredBitmap(oid(3),
				prefixOnly.xor(withTail), tailStored,
				PackBitmapIndex.FLAG_REUSE);
		oldIdx.getBitmaps().add(xorPrefixStored);

		// Asymmetric tail bit: old 71 -> 78
		EWAHCompressedBitmap asymTail = EWAHCompressedBitmap.bitmapOf(5, 71);
		oldIdx.addBitmap(oid(4), asymTail, PackBitmapIndex.FLAG_REUSE);

		// Dense bitmap with running-1 words crossing prefixLen (0..74)
		// Old 70..74 map to 79, 78, 77, 76, 75 in new index.
		EWAHCompressedBitmap denseTail = new EWAHCompressedBitmap();
		for (int i = 0; i < 75; i++) {
			denseTail.set(i);
		}
		oldIdx.addBitmap(oid(5), denseTail, PackBitmapIndex.FLAG_REUSE);

		PackBitmapIndexBuilder newIdx = new PackBitmapIndexBuilder(newObjs);
		PackBitmapIndexRemapper remapper = PackBitmapIndexRemapper
				.newPackBitmapIndex(new BitmapIndexImpl(oldIdx), newIdx);

		// Prefix-only bitmap returned directly as-is
		assertSame(prefixOnly, remapper.getBitmap(oid(1)));

		// XOR-padded prefix-only bitmap also stays uncached and matches bits
		EWAHCompressedBitmap remappedXorPrefix = remapper.getBitmap(oid(3));
		assertNotNull(remappedXorPrefix);
		assertEquals(prefixOnly.toList(), remappedXorPrefix.toList());
		assertFalse(xorPrefixStored.isBase());

		// Tail-reaching bitmap is remapped accurately:
		// old 0 -> 0, old 69 -> 69, old 70 -> 79, old 79 -> 70
		assertEquals(EWAHCompressedBitmap.bitmapOf(0, 69, 70, 79),
				remapper.getBitmap(oid(2)));
		assertEquals(EWAHCompressedBitmap.bitmapOf(5, 78),
				remapper.getBitmap(oid(4)));

		EWAHCompressedBitmap expectedDense = new EWAHCompressedBitmap();
		for (int i = 0; i < prefixLen; i++) {
			expectedDense.set(i);
		}
		for (int i = 75; i < total; i++) {
			expectedDense.set(i);
		}
		assertEquals(expectedDense, remapper.getBitmap(oid(5)));
	}

	@Test
	public void partialPrefixMatch_wordBoundaryThresholds() {
		for (int prefixLen : new int[] { 0, 1, 63, 64, 65 }) {
			int total = 130;
			List<ObjectToPack> oldObjs = new ArrayList<>();
			List<ObjectToPack> newObjs = new ArrayList<>();
			for (int i = 0; i < total; i++) {
				oldObjs.add(otp(i + 1, (i + 1) * 10L));
				long newOff = i < prefixLen ? (i + 1) * 10L
						: (prefixLen + (total - 1 - i) + 1) * 10L;
				newObjs.add(otp(i + 1, newOff));
			}

			PackBitmapIndexBuilder oldIdx = new PackBitmapIndexBuilder(oldObjs);
			// Bitmap with a bit right at prefixLen (must be remapped!)
			EWAHCompressedBitmap atBoundary = EWAHCompressedBitmap
					.bitmapOf(prefixLen);
			oldIdx.addBitmap(oid(1), atBoundary, PackBitmapIndex.FLAG_REUSE);

			// Bitmap with a bit at prefixLen + 65 (running zero word then set)
			EWAHCompressedBitmap farTail = EWAHCompressedBitmap
					.bitmapOf(Math.min(total - 1, prefixLen + 64));
			oldIdx.addBitmap(oid(2), farTail, PackBitmapIndex.FLAG_REUSE);

			PackBitmapIndexBuilder newIdx = new PackBitmapIndexBuilder(newObjs);
			PackBitmapIndexRemapper remapper = PackBitmapIndexRemapper
					.newPackBitmapIndex(new BitmapIndexImpl(oldIdx), newIdx);

			int expectedBoundaryPos = total - 1;
			assertEquals("prefixLen=" + prefixLen,
					EWAHCompressedBitmap.bitmapOf(expectedBoundaryPos),
					remapper.getBitmap(oid(1)));

			int farOldPos = Math.min(total - 1, prefixLen + 64);
			int farNewPos = newIdx.findPosition(oldIdx.getObject(farOldPos));
			assertEquals("prefixLen=" + prefixLen,
					EWAHCompressedBitmap.bitmapOf(farNewPos),
					remapper.getBitmap(oid(2)));
		}
	}

	@Test
	public void shrunkNewIndex_xorPaddedBitmapDoesNotExceedNewObjectCount() {
		// Old index has 100 objects; new index keeps prefix [0..49] and drops
		// unreachable objects [50..99].
		List<ObjectToPack> oldObjs = buildObjects(100, 0);
		List<ObjectToPack> newObjs = buildObjects(50, 0);

		PackBitmapIndexBuilder oldIdx = new PackBitmapIndexBuilder(oldObjs);
		EWAHCompressedBitmap bigBitmap = EWAHCompressedBitmap.bitmapOf(0, 99);
		EWAHCompressedBitmap prefixBitmap = EWAHCompressedBitmap.bitmapOf(0,
				10);
		StoredBitmap bigStored = new StoredBitmap(oid(100), bigBitmap, null,
				PackBitmapIndex.FLAG_REUSE);
		StoredBitmap xorPrefix = new StoredBitmap(oid(1),
				prefixBitmap.xor(bigBitmap), bigStored,
				PackBitmapIndex.FLAG_REUSE);
		oldIdx.getBitmaps().add(bigStored);
		oldIdx.getBitmaps().add(xorPrefix);

		PackBitmapIndexBuilder newIdx = new PackBitmapIndexBuilder(newObjs);
		PackBitmapIndexRemapper remapper = PackBitmapIndexRemapper
				.newPackBitmapIndex(new BitmapIndexImpl(oldIdx), newIdx);

		EWAHCompressedBitmap remapped = remapper.getBitmap(oid(1));
		assertEquals(prefixBitmap.toList(), remapped.toList());
		assertTrue("sizeInBits must not exceed new index object count",
				remapped.sizeInBits() <= newIdx.getObjectCount());
	}

	private static List<ObjectToPack> buildObjects(int count, int offsetBase) {
		List<ObjectToPack> list = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			list.add(otp(i + 1, (offsetBase + i + 1) * 10L));
		}
		return list;
	}

	private static ObjectToPack otp(int oidInt, long offset) {
		ObjectToPack otp = new ObjectToPack(oid(oidInt), Constants.OBJ_COMMIT);
		otp.setOffset(offset);
		return otp;
	}

	private static ObjectId oid(int n) {
		return ObjectId.fromRaw(new int[] { 0, 0, 0, 0, n });
	}
}
