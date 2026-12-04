/*
 * Copyright (c) 2019, Google LLC  and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.transport.connectivity;

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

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
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.transport.PackParser;
import org.eclipse.jgit.transport.ReceiveCommand;
import org.eclipse.jgit.transport.ConnectivityChecker;
import org.eclipse.jgit.transport.ConnectivityChecker.ConnectivityCheckInfo;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

public class IterativeConnectivityCheckerTest {
	@Rule
	public MockitoRule rule = MockitoJUnit.rule();

	private ObjectId branchHeadObjectId;

	private ObjectId openRewiewObjectId;

	private ObjectId newCommitObjectId;
	private ObjectId otherHaveObjectId = ObjectId
			.fromString("DEADBEEFDEADBEEFDEADBEEFDEADBEEFDEADBEEF");

	private Set<ObjectId> advertisedHaves;

	@Mock
	private ConnectivityChecker connectivityCheckerDelegate;

	@Mock
	private ProgressMonitor pm;

	@Mock
	private PackParser parser;

	private RevCommit branchHeadCommitObject;
	private RevCommit openReviewCommitObject;
	private RevCommit newCommitObject;

	private ConnectivityCheckInfo connectivityCheckInfo;
	private IterativeConnectivityChecker connectivityChecker;

	private InMemoryRepository repo;

	private TestRepository<InMemoryRepository> tr;

	@Before
	public void setUp() throws Exception {
		repo = new InMemoryRepository(new DfsRepositoryDescription("test"));
		tr = new TestRepository<>(repo);
		connectivityChecker = new IterativeConnectivityChecker(
				connectivityCheckerDelegate);
		connectivityCheckInfo = new ConnectivityCheckInfo();
		connectivityCheckInfo.setParser(parser);
		connectivityCheckInfo.setRepository(tr.getRepository());
		connectivityCheckInfo.setWalk(tr.getRevWalk());

		branchHeadCommitObject = tr.commit().create();
		branchHeadObjectId = branchHeadCommitObject.getId();

		openReviewCommitObject = tr.commit().create();
		openRewiewObjectId = openReviewCommitObject.getId();

		advertisedHaves = wrap(branchHeadObjectId, openRewiewObjectId,
				otherHaveObjectId);
	}

	@Test
	public void testSuccessfulNewBranchBasedOnOld() throws Exception {
		createNewCommit(branchHeadCommitObject);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo,
				wrap(branchHeadObjectId /* as direct parent */),
				pm);
	}

	@Test
	public void testSuccessfulNewBranchBasedOnOldWithTip() throws Exception {
		createNewCommit(branchHeadCommitObject);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		connectivityChecker.setForcedHaves(wrap(openRewiewObjectId));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo,
				wrap(branchHeadObjectId /* as direct parent */,
						openRewiewObjectId),
				pm);
	}

	@Test
	public void testSuccessfulNewBranchMerge() throws Exception {
		createNewCommit(branchHeadCommitObject, openReviewCommitObject);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo,
				wrap(branchHeadObjectId /* as direct parent */,
						openRewiewObjectId),
				pm);
	}

	@Test
	public void testSuccessfulNewBranchBasedOnNewWithTip() throws Exception {
		createNewCommit();
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		connectivityChecker.setForcedHaves(wrap(openRewiewObjectId));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo, wrap(openRewiewObjectId), pm);
	}

	@Test
	public void testSuccessfulPushOldBranch() throws Exception {
		createNewCommit(branchHeadCommitObject);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(pushOldBranchCommand()));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo, wrap(branchHeadObjectId /* as direct parent */),
				pm);
	}

	@Test
	public void testSuccessfulPushOldBranchMergeCommit() throws Exception {
		createNewCommit(branchHeadCommitObject, openReviewCommitObject);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(pushOldBranchCommand()));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo,
				wrap(branchHeadObjectId /* as direct parent */,
						openRewiewObjectId),
				pm);
	}


	@Test
	public void testNoChecksIfCantFindSubset() throws Exception {
		createNewCommit();
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);
	}

	@Test
	public void testReiterateInCaseNotSuccessful() throws Exception {
		createNewCommit(branchHeadCommitObject);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		doThrow(new MissingObjectException(branchHeadCommitObject,
				Constants.OBJ_COMMIT)).when(connectivityCheckerDelegate)
						.checkConnectivity(connectivityCheckInfo,
								wrap(branchHeadObjectId /* as direct parent */), pm);

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);
	}

	@Test
	public void testDependOnGrandparent() throws Exception {
		RevCommit grandparent = tr.commit(new RevCommit[] {});
		RevCommit parent = tr.commit(grandparent);
		createNewCommit(parent);

		branchHeadCommitObject = tr.commit(grandparent);
		branchHeadObjectId = branchHeadCommitObject.getId();
		tr.getRevWalk().dispose();

		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);
	}

	@Test
	public void testExceedsDefaultCapWithoutCommitGraphFallsBack()
			throws Exception {
		RevCommit tip = createLinearChain(branchHeadCommitObject, 130);
		createNewCommit(tip);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));
		connectivityChecker.setMaxParentsToCheckWithCommitGraph(256);

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);
	}

	@Test
	public void testExceedsDefaultCapWithCommitGraphFindsAdvertisedParent()
			throws Exception {
		RevCommit tip = createLinearChain(branchHeadCommitObject, 150);
		writeCommitGraphFor(tip);
		createNewCommit(tip);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		// Default cap (128) still falls back even when a commit-graph exists.
		try (RevWalk rw = newRevWalkWithoutRetainBody()) {
			connectivityCheckInfo.setWalk(rw);
			connectivityChecker.checkConnectivity(connectivityCheckInfo,
					advertisedHaves, pm);
		}
		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);

		// Raising the commit-graph cap allows finding the advertised ancestor.
		connectivityChecker.setMaxParentsToCheckWithCommitGraph(256);
		try (RevWalk rw = newRevWalkWithoutRetainBody()) {
			connectivityCheckInfo.setWalk(rw);
			connectivityChecker.checkConnectivity(connectivityCheckInfo,
					advertisedHaves, pm);
		}
		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo, wrap(branchHeadObjectId), pm);
	}

	@Test
	public void testCommitGraphRespectsConfiguredCap() throws Exception {
		RevCommit tip = createLinearChain(branchHeadCommitObject, 200);
		writeCommitGraphFor(tip);
		createNewCommit(tip);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));
		connectivityChecker.setMaxParentsToCheckWithCommitGraph(150);

		try (RevWalk rw = newRevWalkWithoutRetainBody()) {
			connectivityCheckInfo.setWalk(rw);
			connectivityChecker.checkConnectivity(connectivityCheckInfo,
					advertisedHaves, pm);
		}

		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);
	}

	@Test
	public void testNonGraphCommitsCappedAtDefaultEvenWithCommitGraph()
			throws Exception {
		writeCommitGraphFor(branchHeadCommitObject);
		RevCommit tip = createLinearChain(branchHeadCommitObject, 135);
		createNewCommit(tip);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));
		connectivityChecker.setMaxParentsToCheckWithCommitGraph(512);

		try (RevWalk rw = newRevWalkWithoutRetainBody()) {
			connectivityCheckInfo.setWalk(rw);
			connectivityChecker.checkConnectivity(connectivityCheckInfo,
					advertisedHaves, pm);
		}

		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);
	}

	@Test
	public void testMixedNonGraphAndCommitGraphAncestors() throws Exception {
		RevCommit graphTip = createLinearChain(branchHeadCommitObject, 150);
		writeCommitGraphFor(graphTip);
		RevCommit nonGraphTip = createLinearChain(graphTip, 10);
		createNewCommit(nonGraphTip);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));
		connectivityChecker.setMaxParentsToCheckWithCommitGraph(256);

		try (RevWalk rw = newRevWalkWithoutRetainBody()) {
			connectivityCheckInfo.setWalk(rw);
			connectivityChecker.checkConnectivity(connectivityCheckInfo,
					advertisedHaves, pm);
		}

		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo, wrap(branchHeadObjectId), pm);
	}

	@Test
	public void testDiamondMergesDeduplicatedByVisitedSet() throws Exception {
		// 10 diamond merges create 2^10 = 1024 paths across only 30 commits.
		RevCommit current = branchHeadCommitObject;
		for (int i = 0; i < 10; i++) {
			RevCommit left = tr.commit(current);
			RevCommit right = tr.commit(current);
			current = tr.commit(left, right);
		}
		createNewCommit(current);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate).checkConnectivity(
				connectivityCheckInfo, wrap(branchHeadObjectId), pm);
	}

	@Test
	public void testMissingParentInWalkFallsBackToAdvertisedHaves()
			throws Exception {
		ObjectId missingParent = ObjectId
				.fromString("1234567890abcdef1234567890abcdef12345678");
		CommitBuilder cb = new CommitBuilder();
		cb.setTreeId(branchHeadCommitObject.getTree().getId());
		PersonIdent ident = new PersonIdent("Author", "author@example.com");
		cb.setAuthor(ident);
		cb.setCommitter(ident);
		cb.setMessage("Commit with missing parent");
		cb.setParentIds(missingParent);
		ObjectId parentWithMissingGrandparentId;
		try (ObjectInserter inserter = tr.getRepository().newObjectInserter()) {
			parentWithMissingGrandparentId = inserter.insert(cb);
			inserter.flush();
		}
		RevCommit parentWithMissingGrandparent = tr.getRevWalk()
				.parseCommit(parentWithMissingGrandparentId);
		createNewCommit(parentWithMissingGrandparent);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));
		connectivityChecker.setForcedHaves(wrap(openRewiewObjectId));

		connectivityChecker.checkConnectivity(connectivityCheckInfo,
				advertisedHaves, pm);

		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);
		verifyNoMoreInteractions(connectivityCheckerDelegate);
	}

	@Test
	public void testZeroMaxParentsWithCommitGraphFallsBack() throws Exception {
		writeCommitGraphFor(branchHeadCommitObject);
		connectivityChecker.setMaxParentsToCheckWithCommitGraph(0);

		createNewCommit(branchHeadCommitObject);
		connectivityCheckInfo.setCommands(
				Collections.singletonList(createNewBrachCommand()));
		try (RevWalk rw = newRevWalkWithoutRetainBody()) {
			connectivityCheckInfo.setWalk(rw);
			connectivityChecker.checkConnectivity(connectivityCheckInfo,
					advertisedHaves, pm);
		}
		verify(connectivityCheckerDelegate)
				.checkConnectivity(connectivityCheckInfo, advertisedHaves, pm);
	}

	@Test
	public void testNegativeMaxParentsThrows() {
		assertThrows(IllegalArgumentException.class, () -> connectivityChecker
				.setMaxParentsToCheckWithCommitGraph(-1));
	}

	private RevCommit createLinearChain(RevCommit base, int length)
			throws Exception {
		RevCommit current = base;
		for (int i = 0; i < length; i++) {
			current = tr.commit(current);
		}
		return current;
	}

	private void writeCommitGraphFor(RevCommit tip) throws Exception {
		tr.update("refs/heads/main", tip);
		new DfsGarbageCollector(repo).setWriteCommitGraph(true).pack(null);
	}

	private RevWalk newRevWalkWithoutRetainBody() {
		RevWalk rw = new RevWalk(repo);
		rw.setRetainBody(false);
		return rw;
	}

	private static Set<ObjectId> wrap(ObjectId... objectIds) {
		return new HashSet<>(Arrays.asList(objectIds));
	}

	private ReceiveCommand createNewBrachCommand() {
		return new ReceiveCommand(ObjectId.zeroId(), newCommitObjectId,
				"totally/a/new/branch");
	}

	private ReceiveCommand pushOldBranchCommand() {
		return new ReceiveCommand(branchHeadObjectId, newCommitObjectId,
				"push/to/an/old/branch");
	}

	private void createNewCommit(RevCommit... parents) throws Exception {
		newCommitObject = tr.commit(parents);
		newCommitObjectId = newCommitObject.getId();
	}

}
