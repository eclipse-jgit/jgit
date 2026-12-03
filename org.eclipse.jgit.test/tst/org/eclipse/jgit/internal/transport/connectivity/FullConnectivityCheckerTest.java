/*
 * Copyright (C) 2026, Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.transport.connectivity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jgit.errors.IncorrectObjectTypeException;
import org.eclipse.jgit.errors.MissingObjectException;
import org.eclipse.jgit.internal.storage.dfs.DfsGarbageCollector;
import org.eclipse.jgit.internal.storage.dfs.DfsRepositoryDescription;
import org.eclipse.jgit.internal.storage.dfs.InMemoryRepository;
import org.eclipse.jgit.junit.TestRepository;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.AsyncObjectLoaderQueue;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectIdSubclassMap;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.revwalk.RevBlob;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTag;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.transport.ConnectivityChecker.ConnectivityCheckInfo;
import org.eclipse.jgit.transport.PackParser;
import org.eclipse.jgit.transport.ReceiveCommand;
import org.eclipse.jgit.transport.ReceiveCommand.Result;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

/** Tests for {@link FullConnectivityChecker}. */
public class FullConnectivityCheckerTest {
	@Rule
	public MockitoRule rule = MockitoJUnit.rule();

	private static class BatchOpenCall {
		final Set<ObjectId> ids;

		final boolean reportMissing;

		boolean released;

		BatchOpenCall(Set<ObjectId> ids, boolean reportMissing) {
			this.ids = ids;
			this.reportMissing = reportMissing;
		}
	}

	private static class TrackingRepository extends InMemoryRepository {
		final List<ObjectId> singleAnyOpens = new ArrayList<>();

		final List<ObjectId> singleTypedOpens = new ArrayList<>();

		final List<BatchOpenCall> batchOpens = new ArrayList<>();

		TrackingRepository() {
			super(new DfsRepositoryDescription("test"));
		}

		void resetTracking() {
			singleAnyOpens.clear();
			singleTypedOpens.clear();
			batchOpens.clear();
		}

		@Override
		public ObjectReader newObjectReader() {
			ObjectReader delegate = super.newObjectReader();
			return new ObjectReader.Filter() {
				@Override
				protected ObjectReader delegate() {
					return delegate;
				}

				@Override
				public ObjectLoader open(AnyObjectId objectId)
						throws MissingObjectException, IOException {
					singleAnyOpens.add(objectId.copy());
					return super.open(objectId);
				}

				@Override
				public ObjectLoader open(AnyObjectId objectId, int typeHint)
						throws MissingObjectException,
						IncorrectObjectTypeException, IOException {
					if (typeHint == ObjectReader.OBJ_ANY) {
						singleAnyOpens.add(objectId.copy());
					} else {
						singleTypedOpens.add(objectId.copy());
					}
					return super.open(objectId, typeHint);
				}

				@Override
				public <T extends ObjectId> AsyncObjectLoaderQueue<T> open(
						Iterable<T> objectIds, boolean reportMissing) {
					Set<ObjectId> ids = new HashSet<>();
					for (T id : objectIds) {
						ids.add(id.copy());
					}
					BatchOpenCall call = new BatchOpenCall(ids, reportMissing);
					batchOpens.add(call);
					AsyncObjectLoaderQueue<T> queue = super.open(objectIds,
							reportMissing);
					return new AsyncObjectLoaderQueue<>() {
						@Override
						public boolean next()
								throws MissingObjectException, IOException {
							return queue.next();
						}

						@Override
						public T getCurrent() {
							return queue.getCurrent();
						}

						@Override
						public ObjectId getObjectId() {
							return queue.getObjectId();
						}

						@Override
						public ObjectLoader open() throws IOException {
							return queue.open();
						}

						@Override
						public boolean cancel(boolean mayInterruptIfRunning) {
							return queue.cancel(mayInterruptIfRunning);
						}

						@Override
						public void release() {
							call.released = true;
							queue.release();
						}
					};
				}
			};
		}
	}

	private static class RecordingProgressMonitor implements ProgressMonitor {
		int beginTasks;

		int endTasks;

		int updates;

		@Override
		public void start(int totalTasks) {
			// noop
		}

		@Override
		public void beginTask(String title, int totalWork) {
			beginTasks++;
		}

		@Override
		public void update(int completed) {
			updates += completed;
		}

		@Override
		public void endTask() {
			endTasks++;
		}

		@Override
		public boolean isCancelled() {
			return false;
		}

		@Override
		public void showDuration(boolean show) {
			// noop
		}
	}

	private TrackingRepository repo;

	private TestRepository<TrackingRepository> tr;

	private FullConnectivityChecker checker;

	private ConnectivityCheckInfo info;

	private Set<ObjectId> haves;

	private RecordingProgressMonitor pm;

	@Mock
	private PackParser parser;

	@Before
	public void setUp() throws Exception {
		repo = new TrackingRepository();
		tr = new TestRepository<>(repo);
		checker = new FullConnectivityChecker();
		info = new ConnectivityCheckInfo();
		info.setRepository(repo);
		info.setParser(parser);
		info.setWalk(tr.getRevWalk());
		haves = new HashSet<>();
		pm = new RecordingProgressMonitor();
	}

	@Test
	public void testBatchOpensHaves() throws Exception {
		RevCommit base = tr.commit().add("f", tr.blob("base")).create();
		RevCommit have1 = tr.commit().add("a", tr.blob("1")).create();
		RevCommit have2 = tr.commit().add("b", tr.blob("2")).create();
		RevCommit have3 = tr.commit().add("c", tr.blob("3")).create();
		RevTag haveTag = tr.tag("v1", have1);
		RevBlob haveBlob = tr.blob("loose-have");
		RevTree haveTree = have2.getTree();

		haves.add(base.getId());
		haves.add(have1.getId());
		haves.add(have2.getId());
		haves.add(have3.getId());
		haves.add(haveTag.getId());
		haves.add(haveBlob.getId());
		haves.add(haveTree.getId());

		RevBlob newBlob = tr.blob("new");
		RevCommit newCommit = tr.commit().parent(base).add("f", newBlob)
				.create();

		info.setCommands(Collections.singletonList(new ReceiveCommand(
				base.getId(), newCommit.getId(), "refs/heads/main")));
		repo.resetTracking();

		checker.checkConnectivity(info, haves, pm);

		assertEquals(1, repo.batchOpens.size());
		BatchOpenCall batchCall = repo.batchOpens.get(0);
		assertTrue(batchCall.reportMissing);
		assertTrue(batchCall.released);
		assertEquals(haves, batchCall.ids);

		// Only the command's newCommit should be opened via single-object
		// OBJ_ANY open(); all haves are batch-opened instead.
		assertEquals(Collections.singletonList(newCommit.getId()),
				repo.singleAnyOpens);
		assertFalse(repo.singleTypedOpens.contains(base.getId()));
		assertFalse(repo.singleTypedOpens.contains(have2.getId()));
		assertFalse(repo.singleTypedOpens.contains(have3.getId()));
		assertFalse(repo.singleTypedOpens.contains(haveTag.getId()));
		assertFalse(repo.singleTypedOpens.contains(haveBlob.getId()));

		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
	}

	@Test
	public void testHavesWithAllObjectTypesAndThinPackMarkTrees()
			throws Exception {
		RevBlob baseBlob = tr.blob("base-blob");
		RevCommit base = tr.commit().add("file", baseBlob).create();
		RevTag tagOfBase = tr.tag("tag-base", base);
		RevTag nestedTag = tr.tag("nested-tag", tagOfBase);
		RevBlob treeBlob = tr.blob("tree-blob");
		RevCommit treeOwner = tr.commit().add("t", treeBlob).create();
		RevTree haveTree = treeOwner.getTree();
		RevBlob directHaveBlob = tr.blob("direct-blob");

		haves.add(nestedTag.getId());
		haves.add(haveTree.getId());
		haves.add(directHaveBlob.getId());

		RevBlob newBlob = tr.blob("new-blob");
		RevCommit newCommit = tr.commit().parent(base).add("new", newBlob)
				.create();

		ObjectIdSubclassMap<ObjectId> newIds = new ObjectIdSubclassMap<>();
		newIds.add(newCommit.getId());
		newIds.add(newCommit.getTree().getId());
		newIds.add(newBlob.getId());
		when(parser.getNewObjectIds()).thenReturn(newIds);

		ObjectIdSubclassMap<ObjectId> baseIds = new ObjectIdSubclassMap<>();
		baseIds.add(baseBlob.getId());
		baseIds.add(treeBlob.getId());
		baseIds.add(directHaveBlob.getId());
		when(parser.getBaseObjectIds()).thenReturn(baseIds);

		info.setCheckObjects(true);
		info.setCommands(Collections.singletonList(new ReceiveCommand(
				base.getId(), newCommit.getId(), "refs/heads/main")));
		repo.resetTracking();

		checker.checkConnectivity(info, haves, pm);

		assertEquals(1, repo.batchOpens.size());
		assertEquals(haves, repo.batchOpens.get(0).ids);
		assertTrue(repo.batchOpens.get(0).released);
		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
	}

	@Test
	public void testThinPackUnreachableBaseFails() throws Exception {
		RevCommit base = tr.commit().add("file", tr.blob("base")).create();
		RevBlob unreachableBlob = tr.blob("secret");
		haves.add(base.getId());

		RevCommit newCommit = tr.commit().parent(base).create();

		ObjectIdSubclassMap<ObjectId> newIds = new ObjectIdSubclassMap<>();
		newIds.add(newCommit.getId());
		newIds.add(newCommit.getTree().getId());
		when(parser.getNewObjectIds()).thenReturn(newIds);

		ObjectIdSubclassMap<ObjectId> baseIds = new ObjectIdSubclassMap<>();
		baseIds.add(unreachableBlob.getId());
		when(parser.getBaseObjectIds()).thenReturn(baseIds);

		info.setCheckObjects(true);
		info.setCommands(Collections.singletonList(new ReceiveCommand(
				base.getId(), newCommit.getId(), "refs/heads/main")));

		MissingObjectException e = assertThrows(MissingObjectException.class,
				() -> checker.checkConnectivity(info, haves, pm));
		assertEquals(unreachableBlob.getId(), e.getObjectId());
		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
	}

	@Test
	public void testEmptyHaves() throws Exception {
		RevBlob blob = tr.blob("root-content");
		RevCommit rootCommit = tr.commit().add("file", blob).create();

		info.setCommands(Collections.singletonList(new ReceiveCommand(
				ObjectId.zeroId(), rootCommit.getId(), "refs/heads/main")));
		repo.resetTracking();

		checker.checkConnectivity(info, haves, pm);

		assertTrue(repo.batchOpens.isEmpty());
		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
		// 1 command + 1 commit + 1 tree + 1 blob = 4
		assertEquals(4, pm.updates);
	}

	@Test
	public void testMissingHaveThrowsMissingObjectException() throws Exception {
		RevCommit base = tr.commit().create();
		ObjectId missingId = ObjectId
				.fromString("deadbeefdeadbeefdeadbeefdeadbeefdeadbeef");
		haves.add(base.getId());
		haves.add(missingId);

		RevCommit newCommit = tr.commit().parent(base).create();
		info.setCommands(Collections.singletonList(new ReceiveCommand(
				base.getId(), newCommit.getId(), "refs/heads/main")));
		repo.resetTracking();

		MissingObjectException e = assertThrows(MissingObjectException.class,
				() -> checker.checkConnectivity(info, haves, pm));
		assertEquals(missingId, e.getObjectId());

		assertEquals(1, repo.batchOpens.size());
		assertTrue(repo.batchOpens.get(0).reportMissing);
		assertTrue(repo.batchOpens.get(0).released);
		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
	}

	@Test
	public void testHaveAlreadyParsedByCommand() throws Exception {
		RevCommit base = tr.commit().add("file", tr.blob("content")).create();
		RevCommit otherHave = tr.commit().add("other", tr.blob("other"))
				.create();
		RevTag newTag = tr.tag("annotated-tag", base);

		haves.add(base.getId());
		haves.add(otherHave.getId());

		// Pushing an annotated tag pointing to base causes markStart(newTag) to
		// peel and parse base before haves are processed.
		info.setCommands(Collections.singletonList(new ReceiveCommand(
				ObjectId.zeroId(), newTag.getId(), "refs/tags/annotated-tag")));
		repo.resetTracking();

		checker.checkConnectivity(info, haves, pm);

		assertEquals(1, repo.batchOpens.size());
		assertEquals(Collections.singleton(otherHave.getId()),
				repo.batchOpens.get(0).ids);
		assertTrue(repo.batchOpens.get(0).released);
		// 1 command + 2 haves + 1 tag object = 4
		assertEquals(4, pm.updates);
		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
	}

	@Test
	public void testNoInterestingCommandsSkipsHaves() throws Exception {
		RevCommit base = tr.commit().create();
		haves.add(base.getId());

		ReceiveCommand deleteCmd = new ReceiveCommand(base.getId(),
				ObjectId.zeroId(), "refs/heads/old",
				ReceiveCommand.Type.DELETE);
		ReceiveCommand alreadyHaveCmd = new ReceiveCommand(ObjectId.zeroId(),
				base.getId(), "refs/heads/dup");
		ReceiveCommand rejectedCmd = new ReceiveCommand(ObjectId.zeroId(),
				tr.commit().create().getId(), "refs/heads/rejected");
		rejectedCmd.setResult(Result.REJECTED_OTHER_REASON);

		info.setCommands(List.of(deleteCmd, alreadyHaveCmd, rejectedCmd));
		repo.resetTracking();

		checker.checkConnectivity(info, haves, pm);

		assertTrue(repo.batchOpens.isEmpty());
		assertTrue(repo.singleAnyOpens.isEmpty());
		assertTrue(repo.singleTypedOpens.isEmpty());
		assertEquals(0, pm.updates);
		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
	}

	@Test
	public void testCommitGraphAvoidsOpeningHaveCommits() throws Exception {
		RevCommit base = tr.branch("refs/heads/main").commit()
				.add("f", tr.blob("base")).create();
		RevCommit have1 = tr.branch("refs/heads/h1").commit()
				.add("a", tr.blob("1")).create();
		RevCommit have2 = tr.branch("refs/heads/h2").commit()
				.add("b", tr.blob("2")).create();
		RevCommit have3 = tr.branch("refs/heads/h3").commit()
				.add("c", tr.blob("3")).create();
		RevTag haveTag = tr.tag("v1", have1);
		tr.update("refs/tags/v1", haveTag);
		RevBlob haveBlob = tr.blob("loose-have");
		tr.update("refs/tags/blob", haveBlob);

		new DfsGarbageCollector(repo).setWriteCommitGraph(true).pack(null);

		RevCommit recentHave = tr.commit().add("r", tr.blob("recent")).create();
		RevBlob newBlob = tr.blob("new");
		RevCommit newCommit = tr.commit().parent(base).add("f", newBlob)
				.create();

		haves.add(base.getId());
		haves.add(have1.getId());
		haves.add(have2.getId());
		haves.add(have3.getId());
		haves.add(recentHave.getId());
		haves.add(haveTag.getId());
		haves.add(haveBlob.getId());

		info.setCommands(Collections.singletonList(new ReceiveCommand(
				base.getId(), newCommit.getId(), "refs/heads/main")));
		repo.resetTracking();

		checker.checkConnectivity(info, haves, pm);

		// Only objects not in the commit-graph should be passed to batch open.
		assertEquals(1, repo.batchOpens.size());
		assertEquals(
				Set.of(recentHave.getId(), haveTag.getId(), haveBlob.getId()),
				repo.batchOpens.get(0).ids);
		assertTrue(repo.batchOpens.get(0).released);

		// None of the commit-graph commits should have been opened from packs
		// (including base, which is newCommit's parent, and have1, which is
		// peeled from haveTag).
		assertEquals(Collections.singletonList(newCommit.getId()),
				repo.singleAnyOpens);
		assertFalse(repo.singleTypedOpens.contains(base.getId()));
		assertFalse(repo.singleTypedOpens.contains(have1.getId()));
		assertFalse(repo.singleTypedOpens.contains(have2.getId()));
		assertFalse(repo.singleTypedOpens.contains(have3.getId()));

		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
	}

	@Test
	public void testCommitGraphAllHavesInGraphSkipsBatchOpen()
			throws Exception {
		RevBlob baseBlob = tr.blob("base-blob");
		RevCommit base = tr.branch("refs/heads/main").commit()
				.add("file", baseBlob).create();
		RevCommit have1 = tr.branch("refs/heads/h1").commit()
				.add("a", tr.blob("1")).create();
		RevCommit have2 = tr.branch("refs/heads/h2").commit()
				.add("b", tr.blob("2")).create();

		new DfsGarbageCollector(repo).setWriteCommitGraph(true).pack(null);

		RevBlob newBlob = tr.blob("new-blob");
		RevCommit newCommit = tr.commit().parent(base).add("new", newBlob)
				.create();

		haves.add(base.getId());
		haves.add(have1.getId());
		haves.add(have2.getId());

		ObjectIdSubclassMap<ObjectId> newIds = new ObjectIdSubclassMap<>();
		newIds.add(newCommit.getId());
		newIds.add(newCommit.getTree().getId());
		newIds.add(newBlob.getId());
		when(parser.getNewObjectIds()).thenReturn(newIds);

		ObjectIdSubclassMap<ObjectId> baseIds = new ObjectIdSubclassMap<>();
		baseIds.add(baseBlob.getId());
		when(parser.getBaseObjectIds()).thenReturn(baseIds);

		info.setCheckObjects(true);
		info.setCommands(Collections.singletonList(new ReceiveCommand(
				base.getId(), newCommit.getId(), "refs/heads/main")));
		repo.resetTracking();

		checker.checkConnectivity(info, haves, pm);

		assertTrue(repo.batchOpens.isEmpty());
		assertEquals(Collections.singletonList(newCommit.getId()),
				repo.singleAnyOpens);
		assertFalse(repo.singleTypedOpens.contains(base.getId()));
		assertFalse(repo.singleTypedOpens.contains(have1.getId()));
		assertFalse(repo.singleTypedOpens.contains(have2.getId()));
		assertEquals(1, pm.beginTasks);
		assertEquals(1, pm.endTasks);
	}
}
