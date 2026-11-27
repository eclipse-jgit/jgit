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

import java.util.concurrent.atomic.AtomicInteger;

/**
 * A value held by a {@link Clock}, cleared when the clock evicts it.
 * <p>
 * Using the value marks the entry hotter, up to its hot limit, and each sweep
 * of the clock over it marks it colder. The clock evicts entries that
 * are not hot.
 *
 * @param <T>
 *            type of the value
 */
public class ClockEntry<T> {
	private final long size;

	private final int hotLimit;

	volatile T value;

	/** Next entry in the clock, {@code null} if not in the clock. */
	ClockEntry<?> next;

	private volatile int hotCount;

	private final AtomicInteger totalHitCount = new AtomicInteger();

	/**
	 * Create an entry that survives one sweep of the clock without being
	 * used.
	 *
	 * @param size
	 *            bytes accounted for the value
	 * @param value
	 *            the value
	 */
	public ClockEntry(long size, T value) {
		this(size, value, 1);
	}

	/**
	 * Create an entry.
	 *
	 * @param size
	 *            bytes accounted for the value
	 * @param value
	 *            the value
	 * @param hotLimit
	 *            number of sweeps of the clock the entry survives without
	 *            being used
	 */
	public ClockEntry(long size, T value, int hotLimit) {
		this.size = size;
		this.value = value;
		this.hotLimit = hotLimit;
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
	 * Get the value and mark it as recently used if it is not hot.
	 * <p>
	 * Unlike {@link #get()} this does not write to the entry while it is hot,
	 * so many threads can call it on every object lookup without contending
	 * on it. The value survives at least one sweep of the clock after it was
	 * last read.
	 *
	 * @return the value, or {@code null} if it was evicted
	 */
	public T getAndMarkIfCold() {
		T v = value;
		if (v != null && !isHot()) {
			markHotter();
		}
		return v;
	}

	/**
	 * Whether the entry is linked into a clock.
	 *
	 * @return {@code true} if the entry is linked into a clock
	 */
	public boolean isInClock() {
		return next != null;
	}

	/** Mark the entry as recently used. */
	public void markHotter() {
		hotCount = Math.min(hotLimit, hotCount + 1);
		totalHitCount.incrementAndGet();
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

	/**
	 * Get the number of times the entry was marked hotter.
	 *
	 * @return the number of times the entry was marked hotter
	 */
	public int getTotalHitCount() {
		return totalHitCount.get();
	}
}
