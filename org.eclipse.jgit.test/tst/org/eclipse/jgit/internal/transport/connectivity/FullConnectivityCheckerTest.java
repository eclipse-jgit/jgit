/*
 * Copyright (C) 2026, Tianyi Gong and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.transport.connectivity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.eclipse.jgit.errors.MissingObjectException;
import org.eclipse.jgit.internal.storage.dfs.DfsGarbageCollector;
import org.eclipse.jgit.internal.storage.dfs.DfsRepositoryDescription;
import org.eclipse.jgit.internal.storage.dfs.InMemoryRepository;
import org.eclipse.jgit.junit.TestRepository;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectIdSubclassMap;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevBlob;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.transport.ConnectivityChecker.ConnectivityCheckInfo;
import org.eclipse.jgit.transport.PackParser;
import org.eclipse.jgit.transport.ReceiveCommand;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

/** Tests {@link FullConnectivityChecker} with object checks enabled. */
@RunWith(Parameterized.class)
public class FullConnectivityCheckerTest {
	@Parameters(name = "bitmaps={0}")
	public static Object[] data() {
		return new Object[] { Boolean.FALSE, Boolean.TRUE };
	}

	@Parameter
	public boolean bitmaps;

	@Rule
	public MockitoRule rule = MockitoJUnit.rule();

	@Mock
	private PackParser parser;

	private TestRepository<InMemoryRepository> tr;

	private RevBlob oldBlob;

	private RevBlob otherBlob;

	private RevBlob hiddenBlob;

	private RevCommit oldCommit;

	private RevCommit base;

	private RevCommit tip;

	private RevCommit other;

	private RevCommit hidden;

	private Set<ObjectId> haves;

	private RevCommit newTip;

	private RevBlob newBlob;

	/**
	 * <pre>
	 * oldCommit --- base --- tip
	 *          \--- replaced --- other
	 * hidden (not advertised)
	 * </pre>
	 */
	@Before
	public void setUp() throws Exception {
		tr = new TestRepository<>(
				new InMemoryRepository(new DfsRepositoryDescription("test")));
		oldBlob = tr.blob("old");
		otherBlob = tr.blob("other");
		hiddenBlob = tr.blob("hidden");
		oldCommit = tr.commit().add("dir/a.txt", oldBlob).add("b.txt", "b")
				.create();
		base = tr.commit().parent(oldCommit).add("dir/a.txt", "base")
				.add("b.txt", "b").create();
		tip = tr.commit().parent(base).add("dir/a.txt", "tip").add("b.txt", "b")
				.create();
		RevCommit replaced = tr.commit().parent(oldCommit)
				.add("other.txt", otherBlob).create();
		other = tr.commit().parent(replaced).add("other.txt", "new").create();
		hidden = tr.commit().add("dir/hidden.txt", hiddenBlob).create();
		tr.update("refs/heads/main", tip);
		tr.update("refs/heads/other", other);
		tr.update("refs/heads/hidden", hidden);
		haves = new HashSet<>(Arrays.asList(tip, other));

		if (bitmaps) {
			new DfsGarbageCollector(tr.getRepository()).pack(null);
		}
		try (ObjectReader reader = tr.getRepository().newObjectReader()) {
			assertEquals(Boolean.valueOf(bitmaps),
					Boolean.valueOf(reader.getBitmapIndex() != null));
		}
	}

	@After
	public void tearDown() {
		tr.close();
	}

	@Test
	public void onlyNewObjects() throws Exception {
		RevBlob blob = tr.blob("new");
		RevCommit c = tr.commit().parent(tip).add("new.txt", blob).create();
		check(c, bases(), c, c.getTree(), blob);
	}

	@Test
	public void deltaBaseInTreeOfTip() throws Exception {
		RevBlob blob = tr.blob("new");
		RevCommit c = tr.commit().parent(oldCommit).add("a.txt", blob).create();
		check(c, bases(tip.getTree(), other.getTree()), c, c.getTree(), blob);
	}

	@Test
	public void deltaBaseInHistoryOfParent() throws Exception {
		RevBlob blob = tr.blob("new");
		RevCommit c = tr.commit().parent(base).add("a.txt", blob).create();
		check(c, bases(oldCommit.getTree(), oldBlob), c, c.getTree(), blob);
	}

	@Test
	public void deltaBaseInHistoryOfOtherBranch() throws Exception {
		RevBlob blob = tr.blob("new");
		RevCommit c = tr.commit().parent(tip).add("a.txt", blob).create();
		check(c, bases(otherBlob), c, c.getTree(), blob);
	}

	@Test
	public void oldCommitAsDeltaBase() throws Exception {
		RevCommit parent = tip;
		for (int i = 0; i < 10; i++) {
			parent = tr.commit().parent(parent).create();
		}
		haves.add(parent);
		RevCommit c = tr.commit().parent(parent).create();
		check(c, bases(oldCommit), c);
	}

	@Test
	public void omittedTreeInHistoryOfParent() throws Exception {
		RevCommit revert = tr.commit().parent(tip).add("dir/a.txt", oldBlob)
				.add("b.txt", "b").create();
		assertEquals(oldCommit.getTree(), revert.getTree());
		check(revert, bases(), revert);
	}

	@Test
	public void omittedBlobInHistoryOfOtherBranch() throws Exception {
		RevCommit c = tr.commit().parent(tip).add("c.txt", otherBlob).create();
		check(c, bases(), c, c.getTree());
	}

	@Test
	public void manyOmittedBlobs() throws Exception {
		RevCommit c = tr.commit().parent(tip).add("c.txt", otherBlob)
				.add("d.txt", oldBlob).create();
		check(c, bases(), c, c.getTree());
	}

	@Test
	public void unreachableParent() throws Exception {
		RevCommit c = tr.commit().parent(hidden).add("a.txt", oldBlob).create();
		assertMissing(hidden, c, bases(), c, c.getTree());
	}

	@Test
	public void unreachableTree() throws Exception {
		RevCommit c = tr.commit().parent(tip).noFiles()
				.add("dir/hidden.txt", hiddenBlob).create();
		assertEquals(hidden.getTree(), c.getTree());
		assertMissing(hidden.getTree(), c, bases(), c);
	}

	@Test
	public void unreachableBlobNextToReachableBlob() throws Exception {
		RevCommit c = tr.commit().parent(tip).add("a.txt", oldBlob)
				.add("hidden.txt", hiddenBlob).add("z.txt", otherBlob).create();
		assertMissing(hiddenBlob, c, bases(), c, c.getTree());
	}

	@Test
	public void unreachableDeltaBase() throws Exception {
		RevBlob blob = tr.blob("new");
		RevCommit c = tr.commit().parent(tip).add("a.txt", blob).create();
		assertMissing(hiddenBlob, c, bases(oldBlob, hiddenBlob), c, c.getTree(),
				blob);
	}

	@Test
	public void mergeOfTwoKnownParentsWithNestedTrees() throws Exception {
		RevCommit left = tr.commit().parent(tip).add("x/y/z.txt", "left")
				.create();
		RevCommit right = tr.commit().parent(other).add("u/v/w.txt", "right")
				.create();
		haves.add(left);
		haves.add(right);
		RevBlob blob = tr.blob("new");
		RevCommit c = tr.commit().parent(left).parent(right)
				.add("u/v/w.txt", "right").add("new.txt", blob).create();
		assertEquals(tr.get(right.getTree(), "u"), tr.get(c.getTree(), "u"));
		check(c, bases(), c, c.getTree(), blob);
	}

	@Test
	public void omittedObjectJustWithinLimit() throws Exception {
		// The walk returns the chain, the root and the end of commits, then
		// the empty tree, the root tree and the blob. One call is spent on
		// the check against the limit itself.
		omittedObjectBelowChain(limit() - 6);
		checkNewTip();
	}

	@Test
	public void omittedObjectJustBeyondLimit() throws Exception {
		RevBlob far = omittedObjectBelowChain(limit() - 5);
		assertEquals(far,
				assertThrows(MissingObjectException.class, this::checkNewTip)
						.getObjectId());
	}

	@Test
	public void deltaBaseInTreeOfRefAfterLimit() throws Exception {
		RevBlob blob = setUpTreeOfRefAfterLimit();
		check(newTip, bases(blob), newTip, newTip.getTree(), newBlob);
	}

	@Test
	public void omittedObjectInTreeOfRefAfterLimit() throws Exception {
		RevBlob blob = setUpTreeOfRefAfterLimit();
		assertMissing(blob, newTip, bases(), newTip, newTip.getTree(), newBlob);
	}

	@Test
	public void deltaBaseInHistoryBeyondLimit() throws Exception {
		// Stale bitmaps: the ref moved past the last repack. Without bitmaps
		// the same happens, only later.
		RevCommit head = chain(tip, limit());
		tr.update("refs/heads/main", head);
		haves.remove(tip);
		haves.add(head);
		RevBlob blob = tr.blob("base");
		RevBlob created = tr.blob("new");
		RevCommit c = tr.commit().parent(head).add("new.txt", created).create();
		assertMissing(blob, c, bases(blob), c, c.getTree(), created);
	}

	private RevBlob omittedObjectBelowChain(int length) throws Exception {
		RevBlob far = tr.blob("far");
		RevCommit root = tr.commit().noParents().noFiles().add("x.txt", far)
				.create();
		RevCommit head = chain(root, length);
		tr.update("refs/heads/far", head);
		haves.clear();
		haves.add(head);
		newBlob = tr.blob("new");
		newTip = tr.commit().parent(head).noFiles().add("x.txt", far)
				.add("new.txt", newBlob).create();
		return far;
	}

	private RevBlob setUpTreeOfRefAfterLimit() throws Exception {
		RevBlob blob = tr.blob("current");
		RevCommit current = tr.commit().noParents().noFiles().add("x.txt", blob)
				.create();
		tr.update("refs/heads/current", current);
		RevCommit head = chain(tip, limit());
		tr.update("refs/heads/main", head);
		haves.remove(tip);
		haves.add(head);
		haves.add(current);
		newBlob = tr.blob("new");
		newTip = tr.commit().parent(head).add("x.txt", blob)
				.add("new.txt", newBlob).create();
		return blob;
	}

	private void checkNewTip() throws Exception {
		check(newTip, bases(), newTip, newTip.getTree(), newBlob);
	}

	/** Mirrors the limits of {@link FullConnectivityChecker}. */
	private int limit() {
		return bitmaps ? 1 << 16 : 1 << 18;
	}

	/** Adds commits with an empty tree on top of parent, in one pack. */
	private RevCommit chain(RevCommit parent, int length) throws Exception {
		RevTree empty = tr.tree();
		PersonIdent who = new PersonIdent(
				new PersonIdent("chain", "chain@example.com"), tr.getInstant());
		ObjectId id = parent;
		try (ObjectInserter ins = tr.getRepository().newObjectInserter()) {
			for (int i = 0; i < length; i++) {
				CommitBuilder b = new CommitBuilder();
				b.setTreeId(empty);
				b.setParentId(id);
				b.setAuthor(who);
				b.setCommitter(who);
				b.setMessage(Integer.toString(i));
				id = ins.insert(b);
			}
			ins.flush();
		}
		tr.tick(1);
		return tr.getRevWalk().parseCommit(id);
	}

	private static ObjectId[] bases(ObjectId... ids) {
		return ids;
	}

	private void assertMissing(ObjectId missing, RevCommit pushed,
			ObjectId[] bases, ObjectId... sent) {
		MissingObjectException e = assertThrows(MissingObjectException.class,
				() -> check(pushed, bases, sent));
		assertEquals(missing, e.getObjectId());
	}

	private void check(RevCommit pushed, ObjectId[] bases, ObjectId... sent)
			throws Exception {
		when(parser.getNewObjectIds()).thenReturn(map(sent));
		lenient().when(parser.getBaseObjectIds()).thenReturn(map(bases));
		ConnectivityCheckInfo info = new ConnectivityCheckInfo();
		info.setRepository(tr.getRepository());
		info.setParser(parser);
		info.setCheckObjects(true);
		info.setCommands(Collections.singletonList(new ReceiveCommand(
				ObjectId.zeroId(), pushed, "refs/heads/new")));
		info.setWalk(tr.getRevWalk());
		new FullConnectivityChecker().checkConnectivity(info, haves,
				NullProgressMonitor.INSTANCE);
	}

	private static ObjectIdSubclassMap<ObjectId> map(ObjectId... ids) {
		ObjectIdSubclassMap<ObjectId> map = new ObjectIdSubclassMap<>();
		for (ObjectId id : ids) {
			map.addIfAbsent(id.copy());
		}
		return map;
	}
}
