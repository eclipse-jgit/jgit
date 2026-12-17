/*
 * Copyright (c) 2026 Qualcomm Technologies, Inc. and/or its subsidiaries and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.merge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.ResetCommand.ResetType;
import org.eclipse.jgit.dircache.DirCacheBuildIterator;
import org.eclipse.jgit.dircache.DirCacheEditor.PathEdit;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.junit.TestRepository;
import org.eclipse.jgit.lib.Config;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.merge.ResolveMerger.MergeFailureReason;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.treewalk.AbstractTreeIterator;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.WorkingTreeIterator;
import org.junit.Before;
import org.junit.Test;

public class ResolveMergerSubtreeTest extends RepositoryTestCase {
	private TestRepository<Repository> tr;

	@Override
	@Before
	public void setUp() throws Exception {
		super.setUp();
		tr = new TestRepository<>(db);
	}

	@Test
	public void subtreesUnchangedByTheirsAreNotWalked() throws Exception {
		RevCommit base = base();
		RevCommit ours = tr.commit().parent(base).add("a/f", "ours").create();
		RevCommit theirs = tr.commit().parent(base).add("b/f", "theirs")
				.create();

		VisitingMerger merger = merge(ours, theirs);

		assertEquals(List.of("a", "b", "b/f", "c", "d"), merger.visited());
		assertEquals(tr.commit().parent(ours).add("b/f", "theirs").create()
				.getTree(), merger.getResultTreeId());
	}

	@Test
	public void subtreeChangedIdenticallyOnBothSidesIsNotWalked()
			throws Exception {
		RevCommit base = base();
		RevCommit ours = tr.commit().parent(base).add("a/f", "same")
				.add("a/g", "new").create();
		RevCommit theirs = tr.commit().parent(base).add("a/f", "same")
				.add("a/g", "new").create();

		VisitingMerger merger = merge(ours, theirs);

		assertEquals(List.of("a", "b", "c", "d"), merger.visited());
		assertEquals(ours.getTree(), merger.getResultTreeId());
	}

	@Test
	public void nestedSubtreeUnchangedByTheirsIsNotWalked() throws Exception {
		RevCommit base = base();
		RevCommit ours = tr.commit().parent(base).add("d/e/f", "ours").create();
		RevCommit theirs = tr.commit().parent(base).add("d/g", "theirs")
				.create();

		VisitingMerger merger = merge(ours, theirs);

		assertEquals(List.of("a", "b", "c", "d", "d/e", "d/g"),
				merger.visited());
		assertEquals(tr.commit().parent(ours).add("d/g", "theirs").create()
				.getTree(), merger.getResultTreeId());
	}

	@Test
	public void subtreeDeletedByOursIsNotAdded() throws Exception {
		RevCommit base = base();
		RevCommit ours = tr.commit().parent(base).rm("a").create();
		RevCommit theirs = tr.commit().parent(base).add("b/f", "theirs")
				.create();

		VisitingMerger merger = merge(ours, theirs);

		assertEquals(tr.commit().parent(ours).add("b/f", "theirs").create()
				.getTree(), merger.getResultTreeId());
	}

	@Test
	public void entriesOfSkippedSubtreeKeepTheirModes() throws Exception {
		ObjectId submodule = ObjectId
				.fromString("0123456789012345678901234567890123456789");
		RevCommit base = tr.commit().add("s/f", "f")
				.edit(entry("s/link", FileMode.SYMLINK, tr.blob("f")))
				.edit(entry("s/module", FileMode.GITLINK, submodule))
				.edit(entry("s/x", FileMode.EXECUTABLE_FILE, tr.blob("x")))
				.add("t/f", "t").create();
		RevCommit ours = tr.commit().parent(base).add("o", "ours").create();
		RevCommit theirs = tr.commit().parent(base).add("t/f", "theirs")
				.create();

		VisitingMerger merger = merge(ours, theirs);

		assertFalse(merger.visited().contains("s/f"));
		ObjectId result = merger.getResultTreeId();
		assertEquals(FileMode.SYMLINK, mode(result, "s/link"));
		assertEquals(FileMode.GITLINK, mode(result, "s/module"));
		assertEquals(FileMode.EXECUTABLE_FILE, mode(result, "s/x"));
		assertEquals(tr.commit().parent(ours).add("t/f", "theirs").create()
				.getTree(), result);
	}

	@Test
	public void subtreeReplacingFileOnBothSidesIsNotWalked() throws Exception {
		RevCommit base = tr.commit().add("a", "file").add("b/f", "b").create();
		RevCommit ours = tr.commit().parent(base).rm("a").add("a/f", "same")
				.create();
		RevCommit theirs = tr.commit().parent(base).rm("a").add("a/f", "same")
				.create();

		VisitingMerger merger = merge(ours, theirs);

		assertFalse(merger.visited().contains("a/f"));
		assertEquals(ours.getTree(), merger.getResultTreeId());
	}

	@Test
	public void subtreeReplacedByFileInTheirsIsWalked() throws Exception {
		RevCommit base = base();
		RevCommit ours = tr.commit().parent(base).add("b/f", "ours").create();
		RevCommit theirs = tr.commit().parent(base).rm("a").add("a", "file")
				.create();

		VisitingMerger merger = merge(ours, theirs);

		assertTrue(merger.visited().contains("a/f"));
		assertEquals(tr.commit().parent(ours).rm("a").add("a", "file").create()
				.getTree(), merger.getResultTreeId());
	}

	@Test
	public void conflictsOutsideSkippedSubtreesAreReported() throws Exception {
		RevCommit base = base();
		RevCommit ours = tr.commit().parent(base).add("c/f", "ours")
				.add("a/f", "ours").create();
		RevCommit theirs = tr.commit().parent(base).add("c/f", "theirs")
				.create();

		VisitingMerger merger = merge(ours, theirs);

		assertEquals(List.of("c/f"), merger.getUnmergedPaths());
		assertEquals(List.of("a", "b", "c", "c/f", "d"), merger.visited());
	}

	@Test
	public void virtualBaseIsMergedIntoFilledDirCache() throws Exception {
		RevCommit m0 = base();
		RevCommit m1 = tr.commit().parent(m0).add("a/f", "m1").add("c/f", "m1")
				.create();
		RevCommit s1 = tr.commit().parent(m0).add("b/f", "s1").create();
		RevCommit m2 = tr.commit().parent(m1).parent(s1).add("b/f", "s1")
				.add("a/g", "m2").create();
		RevCommit s2 = tr.commit().parent(s1).parent(m1).add("a/f", "m1")
				.add("c/f", "m1").add("b/g", "s2").create();

		VisitingMerger merger = merge(m2, s2);

		// The virtual base is merged into a DirCache read from m1.
		assertEquals(2, merger.merges.size());
		assertTrue(merger.merges.get(0).contains("c"));
		assertEquals(tr.commit().parent(m1).add("b/f", "s1").create().getTree(),
				merger.results.get(0));
		assertEquals(List.of("a", "b", "b/f", "b/g", "c", "d"),
				merger.visited());
		assertEquals(tr.commit().parent(m2).add("b/g", "s2").create().getTree(),
				merger.getResultTreeId());
	}

	@Test
	public void indexEntriesBelowSubtreeAreChecked() throws Exception {
		RevCommit base = base();
		RevCommit ours = tr.commit().parent(base).add("a/f", "ours").create();
		RevCommit theirs = tr.commit().parent(base).add("b/f", "theirs")
				.create();
		try (Git git = Git.wrap(db)) {
			git.reset().setMode(ResetType.HARD).setRef(ours.name()).call();
			writeTrashFile("a/f", "staged");
			git.add().addFilepattern("a/f").call();
		}

		VisitingMerger merger = new VisitingMerger(db);

		assertFalse(merger.merge(ours, theirs));
		assertEquals(Map.of("a/f", MergeFailureReason.DIRTY_INDEX),
				merger.getFailingPaths());
	}

	private VisitingMerger merge(RevCommit ours, RevCommit theirs)
			throws IOException {
		try (ObjectInserter inserter = db.newObjectInserter()) {
			VisitingMerger merger = new VisitingMerger(inserter,
					db.getConfig());
			merger.merge(ours, theirs);
			return merger;
		}
	}

	private RevCommit base() throws Exception {
		return tr.commit().add("a/f", "a").add("b/f", "b").add("c/f", "c")
				.add("d/e/f", "d").create();
	}

	private FileMode mode(ObjectId tree, String path) throws IOException {
		try (TreeWalk walk = TreeWalk.forPath(db, path, tree)) {
			return walk.getFileMode(0);
		}
	}

	private static PathEdit entry(String path, FileMode mode, ObjectId id) {
		return new PathEdit(path) {
			@Override
			public void apply(DirCacheEntry ent) {
				ent.setFileMode(mode);
				ent.setObjectId(id);
			}
		};
	}

	private static class VisitingMerger extends RecursiveMerger {
		final List<List<String>> merges = new ArrayList<>();

		final List<ObjectId> results = new ArrayList<>();

		VisitingMerger(ObjectInserter inserter, Config config) {
			super(inserter, config);
		}

		VisitingMerger(Repository repo) {
			super(repo);
		}

		List<String> visited() {
			return merges.get(merges.size() - 1);
		}

		@Override
		protected boolean mergeTrees(AbstractTreeIterator baseTree,
				RevTree headTree, RevTree mergeTree, boolean ignoreConflicts)
				throws IOException {
			merges.add(new ArrayList<>());
			boolean ok = super.mergeTrees(baseTree, headTree, mergeTree,
					ignoreConflicts);
			results.add(resultTree);
			return ok;
		}

		@Override
		protected boolean processEntry(CanonicalTreeParser base,
				CanonicalTreeParser ours, CanonicalTreeParser theirs,
				DirCacheBuildIterator index, WorkingTreeIterator work,
				boolean ignoreConflicts, MergeAttributes attributes)
				throws IOException {
			visited().add(tw.getPathString());
			return super.processEntry(base, ours, theirs, index, work,
					ignoreConflicts, attributes);
		}
	}
}
