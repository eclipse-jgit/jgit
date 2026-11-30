/*
 * Copyright (C) 2026, Yuexin Chen <yuexinchen@tencent.com> and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * AI Disclosure: This file was largely AI-generated. The AI-generated
 * portions are made available under CC0-1.0 and not subject to the
 * project's licence. The human contributor has reviewed and verified
 * that the code is correct.
 *
 * SPDX-License-Identifier: BSD-3-Clause AND CC0-1.0
 * Assisted-by: Tencent With (Claude-5.5-Opus)
 * Assisted-by: Tencent With (Hy4)
 */

package org.eclipse.jgit.diff;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.eclipse.jgit.errors.LargeObjectException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.ObjectStream;
import org.junit.Test;

public class SpanSimilarityIndexTest {
	private static final String NINE_LINES = "line 1\nline 2\nline 3\n"
			+ "line 4\nline 5\nline 6\nline 7\nline 8\nline 9\n";

	@Test
	public void testSpansEndAtLineFeed() {
		SpanSimilarityIndex src = index("a\nb\na\n", true);
		assertEquals(2, src.size());
		assertEquals(6, src.common(src));
		// Each bucket counts at most the bytes found on both sides.
		assertEquals(2, src.common(index("a\n", true)));
	}

	@Test
	public void testSpansEndAfter64Bytes() {
		// Two identical spans of 64 bytes, and one of 2 bytes.
		SpanSimilarityIndex src = index("x".repeat(130), true);
		assertEquals(2, src.size());
		assertEquals(130, src.common(src));
		assertEquals(64, src.common(index("x".repeat(64), true)));
		assertEquals(0, src.common(index("x".repeat(63), true)));
	}

	@Test
	public void testCrOfCrLfIgnoredInText() {
		assertEquals(4,
				index("a\r\nb\r\n", true).common(index("a\nb\n", true)));
		assertEquals(0,
				index("a\r\nb\r\n", false).common(index("a\nb\n", false)));

		// Like C Git, only the CR of a CRLF is ignored.
		assertEquals(0, index("a\rb\n", true).common(index("ab\n", true)));
		assertEquals(0, index("a\r", true).common(index("a", true)));
		assertEquals(2, index("a\r", true).common(index("a\r", false)));
	}

	/**
	 * C Git counts spans hashing into the same bucket as common, even if they
	 * differ. {@code git diff -M} reports the first pair of files as 100%
	 * similar, and the second one as 85% (63 of 74 bytes), so the spans must
	 * collide here as well.
	 */
	@Test
	public void testSpansCollideLikeCGit() {
		SpanSimilarityIndex src = index(NINE_LINES + "line 14003\n", true);
		assertEquals(74, src.common(index(NINE_LINES + "line 28440\n", true)));
		assertEquals(63, src.common(index(NINE_LINES + "line 14009\n", true)));
	}

	@Test
	public void testLargeObjectGivesSameIndex() throws Exception {
		byte[] raw = new byte[3 * 8192];
		for (int i = 0; i < raw.length; i++)
			raw[i] = (byte) (i % 100 == 99 ? '\n' : 'a' + i % 13);
		// A CRLF across two of the chunks read from the stream.
		raw[8191] = '\r';
		raw[8192] = '\n';

		SpanSimilarityIndex bytes = SpanSimilarityIndex.create(raw, true);
		SpanSimilarityIndex stream = SpanSimilarityIndex
				.create(largeLoader(raw), true);
		assertEquals(raw.length - 1, bytes.common(bytes));
		assertEquals(raw.length - 1, bytes.common(stream));
		assertEquals(bytes.size(), stream.size());
	}

	@Test
	public void testBinaryIfNulInFirst8000Bytes() throws Exception {
		byte[] raw = new byte[9000];
		Arrays.fill(raw, (byte) 'a');
		raw[8000] = 0;
		assertFalse(SpanSimilarityIndex.isBinary(smallLoader(raw)));
		assertFalse(SpanSimilarityIndex.isBinary(largeLoader(raw)));

		raw[7999] = 0;
		assertTrue(SpanSimilarityIndex.isBinary(smallLoader(raw)));
		assertTrue(SpanSimilarityIndex.isBinary(largeLoader(raw)));
	}

	private static SpanSimilarityIndex index(String content, boolean text) {
		return SpanSimilarityIndex.create(content.getBytes(UTF_8), text);
	}

	private static ObjectLoader smallLoader(byte[] data) {
		return new ObjectLoader.SmallObject(Constants.OBJ_BLOB, data);
	}

	private static ObjectLoader largeLoader(byte[] data) {
		return new ObjectLoader() {
			@Override
			public int getType() {
				return Constants.OBJ_BLOB;
			}

			@Override
			public long getSize() {
				return data.length;
			}

			@Override
			public boolean isLarge() {
				return true;
			}

			@Override
			public byte[] getCachedBytes() throws LargeObjectException {
				throw new LargeObjectException();
			}

			@Override
			public ObjectStream openStream() {
				return new ObjectStream.SmallStream(Constants.OBJ_BLOB, data);
			}
		};
	}
}
