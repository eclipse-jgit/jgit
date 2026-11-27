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
import org.eclipse.jgit.internal.storage.cache.ClockRing;
import org.eclipse.jgit.internal.storage.cache.ClockEntry;
import org.eclipse.jgit.internal.storage.pack.PackExt;
import org.eclipse.jgit.internal.util.Optionally;
import org.eclipse.jgit.storage.file.WindowCacheConfig;

/**
 * Bounds the heap used by the indexes of {@link Pack}s to
 * {@link WindowCacheConfig#getPackedIndexGitLimit()}.
 * <p>
 * The indexes are held by a {@link ClockRing}, the CLOCK that the DFS block
 * cache uses for its blocks and indexes. When adding an index exceeds the
 * limit, the clock drops the indexes that were not used since its last sweep,
 * and the pack loads them again on next use. Each index of a pack is a
 * separate entry, so a cached reverse index keeps the primary index it was
 * built from in memory even if the clock dropped it, and a cached bitmap index
 * keeps both; a pack that then needs the dropped index loads a second copy. As
 * in DFS the limit is a target rather than a hard bound.
 * <p>
 * Closing a pack frees its indexes; their bytes stay accounted until the
 * clock removes their entries in a later sweep.
 * <p>
 * Installing a configuration with the same limit keeps the clock. Installing
 * a different limit replaces it and drops all indexes held by the old one;
 * packs load them again under the new limit on next use. Indexes
 * loaded while there was no limit are not accounted, so the limit should be
 * set before repositories are opened.
 */
final class PackIndexCache {
	private static volatile Indexes indexes;

	private static long indexesLimit;

	private PackIndexCache() {
	}

	static synchronized void reconfigure(WindowCacheConfig cfg) {
		long limit = cfg.getPackedIndexGitLimit();
		// Keep the clock, and the indexes it holds, if the limit is unchanged.
		if (limit == indexesLimit) {
			return;
		}
		Indexes old = indexes;
		indexes = limit > 0 ? new Indexes(limit) : null;
		indexesLimit = limit;
		if (old != null) {
			// Packs reload the dropped indexes under the new limit.
			old.clock.clear();
		}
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
		Cached<T> cached = new Cached<>(i.add(ext, index, size));
		if (indexes != i) {
			// reconfigure() replaced the clock while the index was added.
			i.clock.clear();
		}
		return cached;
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
		private final ClockRing<Entry<?>> clock;

		private final AtomicLongArray liveBytes = new AtomicLongArray(
				PackExt.values().length);

		private final AtomicLongArray evictions = new AtomicLongArray(
				PackExt.values().length);

		private Indexes(long limit) {
			clock = new ClockRing<>(limit, this::evicted);
		}

		private <T> Entry<T> add(PackExt ext, T index, long size) {
			Entry<T> e = new Entry<>(ext, size, index);
			clock.reserve(size);
			liveBytes.addAndGet(ext.getPosition(), size);
			e.markHotter();
			clock.add(e, 0);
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
			ClockEntry<T> e = entry;
			entry = null;
			if (e != null) {
				e.clear();
			}
		}

		@Override
		public Optional<T> getOptional() {
			ClockEntry<T> e = entry;
			return e != null ? Optional.ofNullable(e.get())
					: Optional.empty();
		}
	}
}
