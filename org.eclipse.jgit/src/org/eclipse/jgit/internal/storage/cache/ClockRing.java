/*
 * Copyright (c) 2024, Google LLC
 * Copyright (c) 2026 Qualcomm Technologies, Inc. and/or its subsidiaries and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.cache;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Holds {@link ClockEntry}s within a limit of bytes, evicting them with the
 * CLOCK algorithm.
 * <p>
 * The bytes of an entry are reserved before it is added. When a reservation
 * exceeds the limit, the clock hand sweeps over the entries: it marks hot
 * entries colder and evicts the others, until the reservation fits.
 *
 * @param <E>
 *            type of the entries
 */
public final class ClockRing<E extends ClockEntry<?>> {
	private final long maxBytes;

	private final Consumer<? super E> listener;

	private final ReentrantLock lock = new ReentrantLock(/* fair= */ true);

	/**
	 * Empty entry the clock starts with, removed by the first sweep. It is
	 * not reported to the listener.
	 */
	private final ClockEntry<?> sentinel = new ClockEntry<>(0, null);

	private ClockEntry<?> hand;

	private long liveBytes;

	/**
	 * Create a clock.
	 *
	 * @param maxBytes
	 *            limit of the bytes of the entries
	 * @param listener
	 *            called with each evicted entry, after its value was cleared,
	 *            with the lock of the clock held
	 */
	public ClockRing(long maxBytes, Consumer<? super E> listener) {
		this.maxBytes = maxBytes;
		this.listener = listener;
		hand = sentinel;
		sentinel.next = sentinel;
	}

	/**
	 * Reserve bytes for an entry, evicting entries until they fit.
	 *
	 * @param bytes
	 *            bytes to reserve
	 */
	@SuppressWarnings("unchecked")
	public void reserve(long bytes) {
		lock.lock();
		try {
			long live = liveBytes + bytes;
			if (maxBytes < live) {
				ClockEntry<?> prev = hand;
				ClockEntry<?> h = hand.next;
				do {
					if (h.isHot()) {
						// Value was recently touched. Cache is still hot so
						// give it another chance, but cool it down a bit.
						h.markColder();
						prev = h;
						h = h.next;
						continue;
					} else if (prev == h) {
						break;
					}

					// No recent access since last scan, kill
					// value and remove from clock.
					ClockEntry<?> dead = h;
					h = h.next;
					prev.next = h;
					dead.next = null;
					dead.value = null;
					live -= dead.getSize();
					if (dead != sentinel) {
						// Only add() links other entries, and it takes an E.
						listener.accept((E) dead);
					}
				} while (maxBytes < live);
				hand = prev;
			}
			liveBytes = live;
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Return reserved bytes that are not used.
	 *
	 * @param bytes
	 *            bytes to return
	 */
	public void credit(long bytes) {
		lock.lock();
		try {
			liveBytes -= bytes;
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Add an entry whose bytes were reserved.
	 *
	 * @param entry
	 *            the entry
	 * @param credit
	 *            reserved bytes the entry does not use, returned as by
	 *            {@link #credit(long)}
	 */
	public void add(E entry, long credit) {
		lock.lock();
		try {
			liveBytes -= credit;
			ClockEntry<?> ptr = hand;
			entry.next = ptr.next;
			ptr.next = entry;
			hand = entry;
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Remove all entries and clear their values, without passing them to the
	 * listener.
	 */
	public void clear() {
		lock.lock();
		try {
			ClockEntry<?> e = hand.next;
			hand.next = null;
			while (e != null) {
				ClockEntry<?> n = e.next;
				e.next = null;
				e.value = null;
				e = n;
			}
			sentinel.next = sentinel;
			hand = sentinel;
			liveBytes = 0;
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Get the bytes reserved and not evicted.
	 *
	 * @return the bytes reserved and not evicted
	 */
	public long getLiveBytes() {
		lock.lock();
		try {
			return liveBytes;
		} finally {
			lock.unlock();
		}
	}
}
