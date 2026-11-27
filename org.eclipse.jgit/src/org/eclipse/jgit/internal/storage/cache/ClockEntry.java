/*
 * Copyright (C) 2008-2011, Google Inc.
 * Copyright (c) 2026 Qualcomm Technologies, Inc. and/or its subsidiaries and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.cache;

/**
 * A value held by a {@link ClockRing}, cleared when the clock evicts it.
 * <p>
 * Using the value marks the entry hotter, up to its hot limit, and each sweep
 * of the clock over it marks it colder. The clock evicts entries that are not
 * hot.
 *
 * @param <T>
 *            type of the value
 */
public class ClockEntry<T> {
	private final long size;

	volatile T value;

	/** Next entry in the clock, {@code null} if not in the clock. */
	ClockEntry<?> next;

	private volatile int hotCount;

	/**
	 * Create an entry.
	 *
	 * @param size
	 *            bytes accounted for the value
	 * @param value
	 *            the value
	 */
	public ClockEntry(long size, T value) {
		this.size = size;
		this.value = value;
	}

	/**
	 * Get the bytes accounted for the value.
	 *
	 * @return the bytes accounted for the value
	 */
	public long getSize() {
		return size;
	}

	/**
	 * Get the value and mark the entry as recently used.
	 *
	 * @return the value, or {@code null} if it was evicted
	 */
	public T get() {
		T v = value;
		if (v != null) {
			markHotter();
		}
		return v;
	}

	/**
	 * Clear the value and mark the entry as not used, so that the next sweep
	 * of the clock removes it. Its bytes stay accounted until then.
	 */
	public void clear() {
		value = null;
		hotCount = 0;
	}

	/**
	 * Whether the entry is linked into a clock.
	 *
	 * @return {@code true} if the entry is linked into a clock
	 */
	public boolean isInClock() {
		return next != null;
	}

	/**
	 * Get the number of sweeps of the clock the entry survives without being
	 * used.
	 *
	 * @return the number of sweeps of the clock the entry survives without
	 *         being used; 1 unless overridden
	 */
	protected int hotLimit() {
		return 1;
	}

	/**
	 * Mark the entry as recently used.
	 * <p>
	 * Does not write to the entry if it is already at its hot limit, so that
	 * threads using a hot entry do not contend on it.
	 */
	public void markHotter() {
		int c = hotCount;
		int n = Math.min(hotLimit(), c + 1);
		if (n != c) {
			hotCount = n;
		}
	}

	/** Mark the entry as used less recently. */
	void markColder() {
		hotCount = Math.max(0, hotCount - 1);
	}

	/**
	 * Whether the entry was used since the last sweep of the clock.
	 *
	 * @return {@code true} if the entry is hot
	 */
	boolean isHot() {
		return hotCount > 0;
	}
}
