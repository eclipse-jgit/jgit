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

import java.io.IOException;
import java.util.Arrays;

import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.ObjectStream;
import org.eclipse.jgit.util.IO;

/**
 * Index of the spans of a file, used to estimate how much of one file was
 * copied from another one.
 * <p>
 * A file is split into spans, each span ending at a LF or after 64 bytes,
 * whichever comes first. For text files the CR of a CRLF sequence is ignored.
 * Every span is hashed into a bucket in the range [0, {@value #HASHBASE}), and
 * the index records the number of bytes falling into each bucket.
 * <p>
 * Splitting and hashing are compatible with {@code diffcore-delta.c} of C Git
 * so that the computed similarity matches the one reported by
 * {@code git diff -M}. Since the number of buckets is bounded, an index never
 * exceeds about 1 MiB.
 */
class SpanSimilarityIndex {
	/**
	 * A prime between 2^16 and 2^17, chosen by C Git to keep the bucket
	 * distribution of real world content reasonably flat.
	 */
	static final int HASHBASE = 107927;

	/** Maximum length of a span. */
	private static final int MAX_SPAN = 64;

	/** Number of leading bytes inspected to tell if content is binary. */
	private static final int FIRST_FEW_BYTES = 8000;

	/** Shift to apply on a bucket before storing it with its count. */
	private static final int KEY_SHIFT = 32;

	/** Mask to extract the count of a bucket. */
	private static final long COUNT_MASK = (1L << KEY_SHIFT) - 1;

	/**
	 * Check if content is binary, using the same rule as C Git: a NUL byte
	 * within the first few bytes.
	 *
	 * @param obj
	 *            content to examine.
	 * @return true if the content is binary.
	 * @throws IOException
	 *             content cannot be read.
	 */
	static boolean isBinary(ObjectLoader obj) throws IOException {
		if (obj.isLarge()) {
			try (ObjectStream in = obj.openStream()) {
				byte[] buf = new byte[FIRST_FEW_BYTES];
				int cnt = IO.readFully(in, buf, 0);
				return hasNul(buf, cnt);
			}
		}
		byte[] raw = obj.getCachedBytes();
		return hasNul(raw, Math.min(raw.length, FIRST_FEW_BYTES));
	}

	private static boolean hasNul(byte[] raw, int end) {
		for (int i = 0; i < end; i++) {
			if (raw[i] == 0)
				return true;
		}
		return false;
	}

	/**
	 * Create the index of the given content.
	 *
	 * @param obj
	 *            content to index.
	 * @param text
	 *            true if the content is text, in which case CRLF sequences
	 *            are hashed as LF.
	 * @return the index.
	 * @throws IOException
	 *             content cannot be read.
	 */
	static SpanSimilarityIndex create(ObjectLoader obj, boolean text)
			throws IOException {
		Builder b = new Builder(text);
		if (obj.isLarge()) {
			try (ObjectStream in = obj.openStream()) {
				byte[] buf = new byte[8192];
				int n;
				while ((n = in.read(buf)) > 0)
					b.hash(buf, 0, n);
			}
		} else {
			byte[] raw = obj.getCachedBytes();
			b.hash(raw, 0, raw.length);
		}
		return b.build();
	}

	/**
	 * Create the index of the given content.
	 *
	 * @param raw
	 *            content to index.
	 * @param text
	 *            true if the content is text, in which case CRLF sequences
	 *            are hashed as LF.
	 * @return the index.
	 */
	static SpanSimilarityIndex create(byte[] raw, boolean text) {
		Builder b = new Builder(text);
		b.hash(raw, 0, raw.length);
		return b.build();
	}

	/**
	 * Buckets and their byte counts, sorted by bucket. Each value stores the
	 * bucket in the upper 32 bits and the count in the lower 32 bits.
	 */
	private final long[] spans;

	private SpanSimilarityIndex(long[] spans) {
		this.spans = spans;
	}

	/**
	 * Compute the number of bytes of the destination which may have been
	 * copied from this source.
	 *
	 * @param dst
	 *            index of the destination.
	 * @return number of bytes found in both this index and {@code dst}.
	 */
	long common(SpanSimilarityIndex dst) {
		long[] src = spans;
		long[] other = dst.spans;
		long common = 0;
		int i = 0;
		int j = 0;
		while (i < src.length && j < other.length) {
			int srcKey = keyOf(src[i]);
			int dstKey = keyOf(other[j]);
			if (srcKey == dstKey) {
				common += Math.min(countOf(src[i]), countOf(other[j]));
				i++;
				j++;
			} else if (srcKey < dstKey) {
				i++;
			} else {
				j++;
			}
		}
		return common;
	}

	/**
	 * Get the approximate memory used by this index.
	 *
	 * @return approximate size of this index in bytes.
	 */
	long getSizeInBytes() {
		return 16 + 8L * spans.length;
	}

	// Testing only
	int size() {
		return spans.length;
	}

	private static int keyOf(long v) {
		return (int) (v >>> KEY_SHIFT);
	}

	private static long countOf(long v) {
		return v & COUNT_MASK;
	}

	/** Splits content into spans and accumulates them per bucket. */
	private static class Builder {
		private static final int INITIAL_HASH_BITS = 9;

		private final boolean text;

		private int[] buckets;

		private int[] counts;

		private int hashBits;

		private int free;

		private int size;

		private int accum1;

		private int accum2;

		private int spanLength;

		private boolean pendingCr;

		Builder(boolean text) {
			this.text = text;
			hashBits = INITIAL_HASH_BITS;
			buckets = new int[1 << hashBits];
			counts = new int[1 << hashBits];
			free = initialFree(hashBits);
		}

		void hash(byte[] raw, int ptr, int end) {
			for (; ptr < end; ptr++) {
				int c = raw[ptr] & 0xff;
				if (text) {
					// Ignore CR in CRLF sequence. The CR is held back
					// until the next byte is known, so that content can
					// be fed in chunks.
					if (pendingCr) {
						pendingCr = false;
						if (c != '\n')
							push('\r');
					}
					if (c == '\r') {
						pendingCr = true;
						continue;
					}
				}
				push(c);
			}
		}

		SpanSimilarityIndex build() {
			if (pendingCr) {
				pendingCr = false;
				push('\r');
			}
			if (spanLength > 0)
				endSpan();

			long[] spans = new long[size];
			int n = 0;
			for (int i = 0; i < counts.length; i++) {
				if (counts[i] != 0) {
					spans[n++] = (((long) buckets[i]) << KEY_SHIFT)
							| (counts[i] & COUNT_MASK);
				}
			}
			Arrays.sort(spans);
			return new SpanSimilarityIndex(spans);
		}

		private void push(int c) {
			int old1 = accum1;
			accum1 = (accum1 << 7) ^ (accum2 >>> 25);
			accum2 = (accum2 << 7) ^ (old1 >>> 25);
			accum1 += c;
			if (++spanLength < MAX_SPAN && c != '\n')
				return;
			endSpan();
		}

		private void endSpan() {
			int bucket = Integer.remainderUnsigned(accum1 + accum2 * 0x61,
					HASHBASE);
			add(bucket, spanLength);
			spanLength = 0;
			accum1 = 0;
			accum2 = 0;
		}

		private void add(int bucket, int cnt) {
			int mask = counts.length - 1;
			int j = bucket & mask;
			for (;;) {
				if (counts[j] == 0) {
					buckets[j] = bucket;
					counts[j] = cnt;
					size++;
					if (--free < 0)
						grow();
					return;
				}
				if (buckets[j] == bucket) {
					counts[j] += cnt;
					return;
				}
				j = (j + 1) & mask;
			}
		}

		private void grow() {
			int[] oldBuckets = buckets;
			int[] oldCounts = counts;

			hashBits++;
			buckets = new int[1 << hashBits];
			counts = new int[1 << hashBits];
			free = initialFree(hashBits) - size;

			int mask = counts.length - 1;
			for (int i = 0; i < oldCounts.length; i++) {
				if (oldCounts[i] == 0)
					continue;
				int j = oldBuckets[i] & mask;
				while (counts[j] != 0)
					j = (j + 1) & mask;
				buckets[j] = oldBuckets[i];
				counts[j] = oldCounts[i];
			}
		}

		private static int initialFree(int bits) {
			// Leave more room in smaller tables, but never let the table
			// get more than about 80% full.
			return (1 << bits) * (bits - 3) / bits;
		}
	}
}
