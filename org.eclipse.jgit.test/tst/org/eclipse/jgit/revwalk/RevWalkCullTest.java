/*
 * Copyright (C) 2009, Google Inc. and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.revwalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.eclipse.jgit.errors.MissingObjectException;
import org.eclipse.jgit.lib.AnyObjectId;
import org.junit.Test;

public class RevWalkCullTest extends RevWalkTestCase {
	@Test
	public void testProperlyCullAllAncestors1() throws Exception {
		// Credit goes to Junio C Hamano <gitster@pobox.com> for this
		// test case in git-core (t/t6009-rev-list-parent.sh)
		//
		// We induce a clock skew so two is dated before one.
		//
		final RevCommit a = commit();
		final RevCommit b = commit(-2400, a);
		final RevCommit c = commit(b);
		final RevCommit d = commit(c);

		markStart(a);
		markUninteresting(d);
		assertNull(rw.next());
	}

	@Test
	public void testProperlyCullAllAncestors2() throws Exception {
		// Despite clock skew on c1 being very old it should not
		// produce, neither should a or b, or any part of that chain.
		//
		final RevCommit a = commit();
		final RevCommit b = commit(a);
		final RevCommit c1 = commit(-5, b);
		final RevCommit c2 = commit(10, b);
		final RevCommit d = commit(c1, c2);

		markStart(d);
		markUninteresting(c1);
		assertCommit(d, rw.next());
		assertCommit(c2, rw.next());
		assertNull(rw.next());
	}

	@Test
	public void testProperlyCullAllAncestors_LongHistory() throws Exception {
		RevCommit a = commit();
		RevCommit b = commit(a);
		for (int i = 0; i < 24; i++) {
			b = commit(b);
			if ((i & 2) == 0)
				markUninteresting(b);
		}
		final RevCommit c = commit(b);

		// TestRepository eagerly parses newly created objects. The current rw
		// is caching that parsed state. To verify that RevWalk itself is lazy,
		// set up a new one.
		rw.close();
		rw = createRevWalk();
		RevCommit a2 = rw.lookupCommit(a);
		markStart(c);
		markUninteresting(b);
		assertCommit(c, rw.next());
		assertNull(rw.next());

		// We should have aborted before we got back so far that "a"
		// would be parsed. Thus, its parents shouldn't be allocated.
		//
		assertNull(a2.getParents());
	}

	@Test
	public void testMissingParentOfUninterestingFailsByDefault()
			throws Exception {
		final RevCommit a = commit();
		final RevCommit b = commit(a);
		final RevCommit c = commit();
		deleteLooseObject(a);

		assertFalse(rw.isIgnoreMissingUninteresting());
		markStart(rw.parseCommit(c));
		markUninteresting(rw.parseCommit(b));
		assertThrows(MissingObjectException.class, () -> {
			while (rw.next() != null) {
				// walk until the missing parent is reached
			}
		});
	}

	@Test
	public void testSkipMissingParentOfUninteresting() throws Exception {
		final RevCommit a = commit();
		final RevCommit b = commit(a);
		final RevCommit c = commit();
		deleteLooseObject(a);

		rw.setIgnoreMissingUninteresting(true);
		markStart(rw.parseCommit(c));
		markUninteresting(rw.parseCommit(b));
		assertEquals(c, rw.next());
		assertNull(rw.next());
	}

	@Test
	public void testDisposeResetsIgnoreMissingUninteresting() {
		rw.setIgnoreMissingUninteresting(true);
		rw.dispose();
		assertFalse(rw.isIgnoreMissingUninteresting());
	}

	@Test
	public void testMissingParentOfInterestingFails() throws Exception {
		final RevCommit a = commit();
		final RevCommit b = commit(a);
		deleteLooseObject(a);

		rw.setIgnoreMissingUninteresting(true);
		markStart(rw.parseCommit(b));
		assertThrows(MissingObjectException.class, () -> rw.next());
	}

	@Test
	public void testMissingParentSharedWithInterestingFails()
			throws Exception {
		// b is newer than c so that it skips a before c reaches it.
		final RevCommit a = commit();
		final RevCommit c = commit(a);
		final RevCommit b = commit(a);
		deleteLooseObject(a);

		rw.setIgnoreMissingUninteresting(true);
		markStart(rw.parseCommit(c));
		markUninteresting(rw.parseCommit(b));
		assertThrows(MissingObjectException.class, () -> {
			while (rw.next() != null) {
				// walk until the missing parent is reached
			}
		});
	}

	private void deleteLooseObject(AnyObjectId id) throws Exception {
		assertTrue(db.getObjectDatabase().fileFor(id).delete());
		// The current rw cached the parsed objects, start with a new one.
		rw.close();
		rw = createRevWalk();
	}
}
