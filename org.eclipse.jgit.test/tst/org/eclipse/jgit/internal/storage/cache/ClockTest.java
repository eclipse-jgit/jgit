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

public class ClockTest {
	private final List<ClockEntry<String>> evicted = new ArrayList<>();

	private final Clock<ClockEntry<String>> clock = new Clock<>(1024,
			evicted::add);

	@Test
	public void evictsEntriesNotUsedSinceLastSweep() {
		ClockEntry<String> a = add("a", 512);
		ClockEntry<String> b = add("b", 512);
		a.get();

		ClockEntry<String> c = add("c", 512);

		assertEquals(List.of(b), evicted);
		assertNull(b.getAndMarkIfCold());
		assertFalse(b.isInClock());
		assertEquals("a", a.getAndMarkIfCold());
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
	public void getAndMarkIfCold_marksOnlyColdEntry() {
		ClockEntry<String> e = new ClockEntry<>(1, "a");
		assertFalse(e.isHot());

		assertEquals("a", e.getAndMarkIfCold());
		assertTrue(e.isHot());
		assertEquals("a", e.getAndMarkIfCold());
		assertEquals(1, e.getTotalHitCount());

		e.markColder();
		assertEquals("a", e.getAndMarkIfCold());
		assertTrue(e.isHot());
		assertEquals(2, e.getTotalHitCount());
	}

	private ClockEntry<String> add(String value, long size) {
		ClockEntry<String> e = new ClockEntry<>(size, value);
		clock.reserve(size);
		clock.add(e);
		return e;
	}
}
