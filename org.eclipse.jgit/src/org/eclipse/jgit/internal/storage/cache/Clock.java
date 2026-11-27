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
public final class Clock<E extends ClockEntry<?>> {
	/**
	 * Notified when an entry is evicted.
	 *
	 * @param <E>
	 *            type of the entries
	 */
	@FunctionalInterface
	public interface EvictionListener<E> {
		/**
		 * Called with the lock of the clock held, after the value of the
		 * entry was cleared.
		 *
		 * @param entry
		 *            the evicted entry
		 */
		void evicted(E entry);
	}

	private final long maxBytes;

	private final EvictionListener<? super E> listener;

	private final ReentrantLock lock = new ReentrantLock(/* fair= */ true);

	/** Entry the hand points at while the clock is empty; never reported. */
	private final ClockEntry<?> sentinel = new ClockEntry<>(0, null);

	private ClockEntry<?> hand;

	private long liveBytes;

	/**
	 * Create a clock.
	 *
	 * @param maxBytes
	 *            limit of the bytes of the entries
	 * @param listener
	 *            notified of evicted entries
	 */
	public Clock(long maxBytes, EvictionListener<? super E> listener) {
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
						listener.evicted((E) dead);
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
	 */
	public void add(E entry) {
		lock.lock();
		try {
			ClockEntry<?> ptr = hand;
			entry.next = ptr.next;
			ptr.next = entry;
			hand = entry;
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
