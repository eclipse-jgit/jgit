/*
 * Copyright (c) 2026 Qualcomm Technologies, Inc. and/or its subsidiaries and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.cache;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class ClockRingTest {
	private final List<ClockEntry<String>> evicted = new ArrayList<>();

	private final ClockRing<ClockEntry<String>> clock = new ClockRing<>(1024,
			evicted::add);

	@Test
	public void evictsEntriesNotUsedSinceLastSweep() {
		ClockEntry<String> a = add("a", 512);
		ClockEntry<String> b = add("b", 512);
		a.get();

		ClockEntry<String> c = add("c", 512);

		assertEquals(List.of(b), evicted);
		assertNull(b.get());
		assertFalse(b.isInClock());
		assertEquals("a", a.get());
		assertTrue(c.isInClock());
		assertEquals(1024, clock.getLiveBytes());
	}

	@Test
	public void creditReturnsUnusedBytes() {
		clock.reserve(1024);
		clock.credit(1024);
		add("a", 1024);

		assertTrue(evicted.isEmpty());
		assertEquals(1024, clock.getLiveBytes());
	}

	@Test
	public void addCreditsUnusedBytes() {
		ClockEntry<String> a = new ClockEntry<>(256, "a");
		clock.reserve(512);
		clock.add(a, 256);
		add("b", 768);

		assertTrue(evicted.isEmpty());
		assertEquals(1024, clock.getLiveBytes());
	}

	@Test
	public void markHotter_saturatesAtHotLimit() {
		ClockEntry<String> e = new ClockEntry<>(1, "a") {
			@Override
			protected int hotLimit() {
				return 2;
			}
		};
		e.markHotter();
		e.markHotter();
		e.markHotter();

		e.markColder();
		assertTrue(e.isHot());
		e.markColder();
		assertFalse(e.isHot());
	}

	@Test
	public void clearRemovesAllEntries() {
		ClockEntry<String> a = add("a", 512);
		ClockEntry<String> b = add("b", 512);

		clock.clear();

		assertNull(a.get());
		assertNull(b.get());
		assertFalse(a.isInClock());
		assertFalse(b.isInClock());
		assertEquals(0, clock.getLiveBytes());
		ClockEntry<String> c = add("c", 1024);
		assertTrue(evicted.isEmpty());
		assertEquals("c", c.get());
	}

	@Test
	public void clearedEntryIsEvictedFirst() {
		ClockEntry<String> a = add("a", 512);
		add("b", 512);
		a.get();

		a.clear();

		assertNull(a.get());
		assertEquals(1024, clock.getLiveBytes());
		add("c", 512);
		assertEquals(List.of(a), evicted);
	}

	private ClockEntry<String> add(String value, long size) {
		ClockEntry<String> e = new ClockEntry<>(size, value);
		clock.reserve(size);
		clock.add(e, 0);
		return e;
	}
}
