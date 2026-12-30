/*
 * Copyright (C) 2018, Google LLC. and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.dfs;

import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.COMPACT;
import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.GC;
import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.GC_PART;
import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.GC_REST;
import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.GC_REST_PART;
import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.INSERT;
import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.RECEIVE;
import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.UNREACHABLE_GARBAGE;
import static org.eclipse.jgit.internal.storage.pack.PackExt.INDEX;
import static org.eclipse.jgit.internal.storage.pack.PackExt.PACK;
import static org.junit.Assert.assertEquals;

import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource;
import org.junit.Before;
import org.junit.Test;

public final class DfsPackDescriptionTest {
	private AtomicInteger counter;

	@Before
	public void setUp() {
		counter = new AtomicInteger();
	}

	@Test
	public void objectLookupComparatorEqual() throws Exception {
		DfsPackDescription a = create(RECEIVE);
		a.setFileSize(PACK, 1);
		a.setFileSize(INDEX, 1);
		a.setLastModified(1);
		a.setObjectCount(1);
		a.setMaxUpdateIndex(1);

		DfsPackDescription b = create(INSERT);
		b.setFileSize(PACK, 1);
		b.setFileSize(INDEX, 2);
		b.setLastModified(1);
		b.setObjectCount(1);
		b.setMaxUpdateIndex(2);

		assertComparesEqual(DfsPackDescription.objectLookupComparator(), a, b);
	}

	@Test
	public void objectLookupComparatorPackSource() throws Exception {
		DfsPackDescription a = create(COMPACT);
		a.setFileSize(PACK, 2);
		a.setLastModified(1);
		a.setObjectCount(2);

		DfsPackDescription b = create(GC);
		b.setFileSize(PACK, 1);
		b.setLastModified(2);
		b.setObjectCount(1);

		assertComparesLessThan(DfsPackDescription.objectLookupComparator(), a, b);
	}

	@Test
	public void objectLookupComparatorCustomPackSourceComparator()
			throws Exception {
		DfsPackDescription a = create(GC);

		DfsPackDescription b = create(COMPACT);

		assertComparesLessThan(DfsPackDescription.objectLookupComparator(), b, a);
		assertComparesLessThan(
				DfsPackDescription.objectLookupComparator(
					new PackSource.ComparatorBuilder()
								.add(GC, GC_PART)
								.add(INSERT, RECEIVE, GC_REST, GC_REST_PART,
										UNREACHABLE_GARBAGE)
						.add(COMPACT)
						.build()),
				a, b);
	}

	@Test
	public void objectLookupComparatorGcFileSize() throws Exception {
		// a is older and smaller.
		DfsPackDescription a = create(GC_REST);
		a.setFileSize(PACK, 100);
		a.setLastModified(1);
		a.setObjectCount(2);

		// b is newer and larger.
		DfsPackDescription b = create(GC_REST);
		b.setFileSize(PACK, 200);
		b.setLastModified(2);
		b.setObjectCount(1);

		// Since they have the same GC type, tiebreaker is size, and a comes first.
		assertComparesLessThan(DfsPackDescription.objectLookupComparator(), a, b);
	}

	@Test
	public void objectLookupComparatorNonGcLastModified()
			throws Exception {
		// a is older and smaller.
		DfsPackDescription a = create(INSERT);
		a.setFileSize(PACK, 100);
		a.setLastModified(1);
		a.setObjectCount(2);

		// b is newer and larger.
		DfsPackDescription b = create(INSERT);
		b.setFileSize(PACK, 200);
		b.setLastModified(2);
		b.setObjectCount(1);

		// Since they have the same type but not GC, tiebreaker is last modified,
		// and b comes first.
		assertComparesLessThan(DfsPackDescription.objectLookupComparator(), b, a);
	}

	@Test
	public void objectLookupComparatorObjectCount() throws Exception {
		DfsPackDescription a = create(INSERT);
		a.setObjectCount(1);

		DfsPackDescription b = create(INSERT);
		b.setObjectCount(2);

		assertComparesLessThan(DfsPackDescription.objectLookupComparator(), a, b);
	}

	@Test
	public void midxPackComparatorPackSource() throws Exception {
		DfsPackDescription gc = create(GC);
		gc.setLastModified(100);
		gc.setFileSize(PACK, 10);

		DfsPackDescription gcPart = create(GC_PART);
		gcPart.setLastModified(1);
		gcPart.setFileSize(PACK, 1000);

		DfsPackDescription gcRest = create(GC_REST);
		DfsPackDescription gcRestPart = create(GC_REST_PART);
		DfsPackDescription compact = create(COMPACT);
		DfsPackDescription insert = create(INSERT);
		DfsPackDescription receive = create(RECEIVE);
		DfsPackDescription garbage = create(UNREACHABLE_GARBAGE);

		Comparator<DfsPackDescription> cmp = DfsPackDescription
				.midxPackComparator();
		assertComparesLessThan(cmp, gc, gcPart);
		assertComparesLessThan(cmp, gcPart, gcRest);
		assertComparesLessThan(cmp, gcRest, gcRestPart);
		assertComparesLessThan(cmp, gcRestPart, compact);
		assertComparesLessThan(cmp, compact, insert);
		assertComparesLessThan(cmp, compact, receive);
		assertComparesLessThan(cmp, insert, garbage);
		assertComparesLessThan(cmp, receive, garbage);
	}

	@Test
	public void midxPackComparatorGcPartLastModifiedBeforeFileSize()
			throws Exception {
		// Older and smaller GC_PART must sort before newer and larger GC_PART
		// to keep preserved packs as a stable prefix in the MIDX.
		DfsPackDescription olderSmaller = create(GC_PART);
		olderSmaller.setLastModified(1);
		olderSmaller.setFileSize(PACK, 100);
		olderSmaller.setObjectCount(10);

		DfsPackDescription newerLarger = create(GC_PART);
		newerLarger.setLastModified(2);
		newerLarger.setFileSize(PACK, 500);
		newerLarger.setObjectCount(50);

		assertComparesLessThan(DfsPackDescription.midxPackComparator(),
				olderSmaller, newerLarger);

		// Same behavior for GC_REST_PART.
		DfsPackDescription olderRest = create(GC_REST_PART);
		olderRest.setLastModified(1);
		olderRest.setFileSize(PACK, 100);

		DfsPackDescription newerRest = create(GC_REST_PART);
		newerRest.setLastModified(2);
		newerRest.setFileSize(PACK, 500);

		assertComparesLessThan(DfsPackDescription.midxPackComparator(),
				olderRest, newerRest);
	}

	@Test
	public void midxPackComparatorFileSizeTieBreaker() throws Exception {
		DfsPackDescription larger = create(GC_PART);
		larger.setLastModified(10);
		larger.setFileSize(PACK, 500);
		larger.setObjectCount(10);

		DfsPackDescription smaller = create(GC_PART);
		smaller.setLastModified(10);
		smaller.setFileSize(PACK, 100);
		smaller.setObjectCount(50);

		assertComparesLessThan(DfsPackDescription.midxPackComparator(), larger,
				smaller);
	}

	@Test
	public void midxPackComparatorObjectCountTieBreaker() throws Exception {
		DfsPackDescription moreObjects = create(GC_PART);
		moreObjects.setLastModified(10);
		moreObjects.setFileSize(PACK, 100);
		moreObjects.setObjectCount(50);

		DfsPackDescription fewerObjects = create(GC_PART);
		fewerObjects.setLastModified(10);
		fewerObjects.setFileSize(PACK, 100);
		fewerObjects.setObjectCount(10);

		assertComparesLessThan(DfsPackDescription.midxPackComparator(),
				moreObjects, fewerObjects);
	}

	@Test
	public void midxPackComparatorPackNameTieBreaker() throws Exception {
		DfsRepositoryDescription repo = new DfsRepositoryDescription("repo");
		DfsPackDescription a = new DfsPackDescription(repo, "pack_a", GC_PART);
		a.setLastModified(10);
		a.setFileSize(PACK, 100);
		a.setObjectCount(10);

		DfsPackDescription b = new DfsPackDescription(repo, "pack_b", GC_PART);
		b.setLastModified(10);
		b.setFileSize(PACK, 100);
		b.setObjectCount(10);

		DfsPackDescription aCopy = new DfsPackDescription(repo, "pack_a",
				GC_PART);
		aCopy.setLastModified(10);
		aCopy.setFileSize(PACK, 100);
		aCopy.setObjectCount(10);

		assertComparesLessThan(DfsPackDescription.midxPackComparator(), a, b);
		assertComparesEqual(DfsPackDescription.midxPackComparator(), a, aCopy);
	}

	@Test
	public void reftableComparatorEqual() throws Exception {
		DfsPackDescription a = create(INSERT);
		a.setFileSize(PACK, 100);
		a.setObjectCount(1);

		DfsPackDescription b = create(INSERT);
		b.setFileSize(PACK, 200);
		a.setObjectCount(2);

		assertComparesEqual(DfsPackDescription.reftableComparator(), a, b);
	}

	@Test
	public void reftableComparatorPackSource() throws Exception {
		DfsPackDescription a = create(INSERT);
		a.setMaxUpdateIndex(1);
		a.setLastModified(1);

		DfsPackDescription b = create(GC);
		b.setMaxUpdateIndex(2);
		b.setLastModified(2);

		assertComparesLessThan(DfsPackDescription.reftableComparator(), b, a);
	}

	@Test
	public void reftableComparatorMaxUpdateIndex() throws Exception {
		DfsPackDescription a = create(INSERT);
		a.setMaxUpdateIndex(1);
		a.setLastModified(2);

		DfsPackDescription b = create(INSERT);
		b.setMaxUpdateIndex(2);
		b.setLastModified(1);

		assertComparesLessThan(DfsPackDescription.reftableComparator(), a, b);
	}

	@Test
	public void reftableComparatorLastModified() throws Exception {
		DfsPackDescription a = create(INSERT);
		a.setLastModified(1);

		DfsPackDescription b = create(INSERT);
		b.setLastModified(2);

		assertComparesLessThan(DfsPackDescription.reftableComparator(), a, b);
	}

	@Test
	public void reuseComparatorEqual() throws Exception {
		DfsPackDescription a = create(RECEIVE);
		a.setFileSize(PACK, 1);
		a.setFileSize(INDEX, 1);
		a.setLastModified(1);
		a.setObjectCount(1);
		a.setMaxUpdateIndex(1);

		DfsPackDescription b = create(INSERT);
		b.setFileSize(PACK, 2);
		b.setFileSize(INDEX, 2);
		b.setLastModified(2);
		b.setObjectCount(2);
		b.setMaxUpdateIndex(2);

		assertComparesEqual(DfsPackDescription.reuseComparator(), a, b);
	}

	@Test
	public void reuseComparatorGcPackSize() throws Exception {
		DfsPackDescription a = create(GC_REST);
		a.setFileSize(PACK, 1);
		a.setFileSize(INDEX, 1);
		a.setLastModified(2);
		a.setObjectCount(1);
		a.setMaxUpdateIndex(1);

		DfsPackDescription b = create(GC_REST);
		b.setFileSize(PACK, 2);
		b.setFileSize(INDEX, 2);
		b.setLastModified(1);
		b.setObjectCount(2);
		b.setMaxUpdateIndex(2);

		assertComparesLessThan(DfsPackDescription.reuseComparator(), b, a);
	}

	private DfsPackDescription create(PackSource source) {
		return new DfsPackDescription(
				new DfsRepositoryDescription("repo"),
				"pack_" + counter.incrementAndGet(),
				source);
	}

	private static <T> void assertComparesEqual(
			Comparator<T> comparator, T o1, T o2) {
		assertEquals(
				"first object must compare equal to itself",
				0, comparator.compare(o1, o1));
		assertEquals(
				"second object must compare equal to itself",
				0, comparator.compare(o2, o2));
		assertEquals(
				"first object must compare equal to second object",
				0, comparator.compare(o1, o2));
	}

	private static <T> void assertComparesLessThan(
			Comparator<T> comparator, T o1, T o2) {
		assertEquals(
				"first object must compare equal to itself",
				0, comparator.compare(o1, o1));
		assertEquals(
				"second object must compare equal to itself",
				0, comparator.compare(o2, o2));
		assertEquals(
				"first object must compare less than second object",
				-1, comparator.compare(o1, o2));
	}
}
