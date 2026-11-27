/*
 * Copyright (c) 2026 Qualcomm Technologies, Inc. and/or its subsidiaries and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.storage.file;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLongArray;

import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.internal.storage.cache.Clock;
import org.eclipse.jgit.internal.storage.cache.ClockEntry;
import org.eclipse.jgit.internal.storage.pack.PackExt;
import org.eclipse.jgit.internal.util.Optionally;
import org.eclipse.jgit.storage.file.WindowCacheConfig;

/**
 * Bounds the heap used by the indexes of {@link Pack}s to
 * {@link WindowCacheConfig#getPackedIndexGitLimit()}.
 * <p>
 * The indexes are held by a {@link Clock}, the CLOCK that the DFS block cache
 * uses for its blocks and indexes. When adding an index exceeds the limit, the
 * clock drops the indexes that were not used since its last sweep, and the
 * pack loads them again on next use. Each index of a pack is a separate entry,
 * so a cached bitmap index keeps the primary and reverse index it refers to in
 * memory even if they were dropped; as in DFS the limit is a target rather
 * than a hard bound.
 * <p>
 * The indexes of a closed pack stay in the clock until it drops them. The
 * limit is meant to be set once, before repositories are opened: installing a
 * configuration with the same limit keeps the clock, but indexes loaded under
 * a different limit are not accounted.
 */
final class PackIndexCache {
	private static volatile Indexes indexes;

	private static long indexesLimit;

	private PackIndexCache() {
	}

	static synchronized void reconfigure(WindowCacheConfig cfg) {
		long limit = cfg.getPackedIndexGitLimit();
		// A new clock would not account the indexes held by the current one.
		if (limit == indexesLimit) {
			return;
		}
		indexes = limit > 0 ? new Indexes(limit) : null;
		indexesLimit = limit;
	}

	/**
	 * Hold an index in the cache, if a limit is configured.
	 *
	 * @param ext
	 *            type of the index
	 * @param index
	 *            the index
	 * @param size
	 *            estimated heap bytes used by the index
	 * @return the index held by the cache, or {@code null} if there is no
	 *         limit
	 */
	@Nullable
	static <T> Optionally<T> put(PackExt ext, T index, long size) {
		Indexes i = indexes;
		if (i == null) {
			return null;
		}
		return new Cached<>(i.add(ext, index, size));
	}

	/**
	 * Get the indexes held under the current limit.
	 *
	 * @return the indexes held under the current limit, or {@code null} if
	 *         there is no limit
	 */
	@Nullable
	static Indexes getIndexes() {
		return indexes;
	}

	/** The indexes held under one limit. */
	static final class Indexes {
		private final Clock<Entry<?>> clock;

		private final AtomicLongArray liveBytes = new AtomicLongArray(
				PackExt.values().length);

		private final AtomicLongArray evictions = new AtomicLongArray(
				PackExt.values().length);

		private Indexes(long limit) {
			clock = new Clock<>(limit, this::evicted);
		}

		private <T> Entry<T> add(PackExt ext, T index, long size) {
			Entry<T> e = new Entry<>(ext, size, index);
			clock.reserve(size);
			liveBytes.addAndGet(ext.getPosition(), size);
			e.markHotter();
			clock.add(e);
			return e;
		}

		private void evicted(Entry<?> e) {
			liveBytes.addAndGet(e.ext.getPosition(), -e.getSize());
			evictions.incrementAndGet(e.ext.getPosition());
		}

		/**
		 * Get the bytes held for one type of index.
		 *
		 * @param ext
		 *            type of the index
		 * @return estimated heap bytes of the indexes of this type
		 */
		long getLiveBytes(PackExt ext) {
			return liveBytes.get(ext.getPosition());
		}

		/**
		 * Get the number of dropped indexes of one type.
		 *
		 * @param ext
		 *            type of the index
		 * @return number of indexes of this type dropped by the clock
		 */
		long getEvictions(PackExt ext) {
			return evictions.get(ext.getPosition());
		}
	}

	private static final class Entry<T> extends ClockEntry<T> {
		final PackExt ext;

		Entry(PackExt ext, long size, T index) {
			super(size, index);
			this.ext = ext;
		}
	}

	private static final class Cached<T> implements Optionally<T> {
		private volatile ClockEntry<T> entry;

		Cached(ClockEntry<T> entry) {
			this.entry = entry;
		}

		@Override
		public void clear() {
			entry = null;
		}

		@Override
		public Optional<T> getOptional() {
			ClockEntry<T> e = entry;
			return e != null ? Optional.ofNullable(e.getAndMarkIfCold())
					: Optional.empty();
		}
	}
}
