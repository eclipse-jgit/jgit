/*
 * Copyright (C) 2026, vogella GmbH and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.api;

import static org.eclipse.jgit.lib.Constants.HEAD;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;

import org.eclipse.jgit.api.errors.BranchCheckedOutException;
import org.eclipse.jgit.api.errors.RefAlreadyExistsException;
import org.eclipse.jgit.api.errors.RefNotFoundException;
import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.junit.JGitTestUtil;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.util.FileUtils;
import org.junit.Before;
import org.junit.Test;

public class WorktreeAddCommandTest extends RepositoryTestCase {
	private Git git;

	private RevCommit initial;

	private RevCommit second;

	private File worktreesRoot;

	@Override
	@Before
	public void setUp() throws Exception {
		super.setUp();
		git = new Git(db);
		writeTrashFile("a.txt", "a");
		git.add().addFilepattern("a.txt").call();
		initial = git.commit().setMessage("initial").call();
		writeTrashFile("b.txt", "b");
		git.add().addFilepattern("b.txt").call();
		second = git.commit().setMessage("second").call();
		worktreesRoot = createTempDirectory("worktrees");
	}

	@Test
	public void addsDetachedWorktreeAtHead() throws Exception {
		File path = newPath("wt");

		Worktree wt = git.worktreeAdd().setPath(path).call();

		assertEquals("wt", wt.getName());
		assertEquals(path, wt.getWorkTree());
		assertTrue(wt.isDetached());
		assertEquals(second, wt.getHead());
		assertFalse(wt.isLocked());
		assertTrue(new File(path, "a.txt").isFile());
		assertTrue(new File(path, "b.txt").isFile());
		assertClean(wt);
		assertEquals(2, git.worktreeList().call().size());
	}

	@Test
	public void addsDetachedWorktreeAtStartPoint() throws Exception {
		Worktree wt = git.worktreeAdd().setPath(newPath("wt"))
				.setStartPoint(initial.name()).call();

		assertEquals(initial, wt.getHead());
		assertFalse(new File(wt.getWorkTree(), "b.txt").exists());
		assertClean(wt);
	}

	@Test
	public void checksOutExistingBranch() throws Exception {
		git.branchCreate().setName("topic").setStartPoint(initial).call();

		Worktree wt = git.worktreeAdd().setPath(newPath("wt"))
				.setBranch("topic").call();

		assertEquals("refs/heads/topic", wt.getBranch());
		assertEquals(initial, wt.getHead());
		assertClean(wt);
	}

	@Test
	public void refusesBranchCheckedOutInOtherWorktree() throws Exception {
		BranchCheckedOutException e = assertThrows(
				BranchCheckedOutException.class, () -> git.worktreeAdd()
						.setPath(newPath("wt")).setBranch("master").call());

		assertEquals("refs/heads/master", e.getBranch());
		assertEquals(db.getWorkTree(), e.getWorkTree());
		assertFalse(newPath("wt").exists());
		assertEquals(1, git.worktreeList().call().size());
	}

	@Test
	public void forceChecksOutBranchCheckedOutInOtherWorktree()
			throws Exception {
		Worktree wt = git.worktreeAdd().setPath(newPath("wt"))
				.setBranch("master").setForce(true).call();

		assertEquals("refs/heads/master", wt.getBranch());
	}

	@Test
	public void createsBranchAtStartPoint() throws Exception {
		Worktree wt = git.worktreeAdd().setPath(newPath("wt"))
				.setBranch("feature").setCreateBranch(true)
				.setStartPoint(initial.name()).call();

		assertEquals("refs/heads/feature", wt.getBranch());
		assertEquals(initial, db.exactRef("refs/heads/feature").getObjectId());
		assertClean(wt);
	}

	@Test
	public void refusesToCreateExistingBranch() throws Exception {
		assertThrows(RefAlreadyExistsException.class,
				() -> git.worktreeAdd().setPath(newPath("wt"))
						.setBranch("master").setCreateBranch(true).call());
	}

	@Test
	public void refusesUnknownStartPoint() throws Exception {
		assertThrows(RefNotFoundException.class, () -> git.worktreeAdd()
				.setPath(newPath("wt")).setStartPoint("does-not-exist").call());
		assertFalse(new File(db.getCommonDirectory(), "worktrees/wt").exists());
	}

	@Test
	public void createsOrphanBranch() throws Exception {
		Worktree wt = git.worktreeAdd().setPath(newPath("wt"))
				.setBranch("orphan").setOrphan(true).call();

		assertEquals("refs/heads/orphan", wt.getBranch());
		assertNull(wt.getHead());
		assertNull(db.exactRef("refs/heads/orphan"));
		assertEquals(1, wt.getWorkTree().list().length);
	}

	@Test
	public void addsWithoutCheckout() throws Exception {
		Worktree wt = git.worktreeAdd().setPath(newPath("wt"))
				.setCheckout(false).call();

		assertEquals(second, wt.getHead());
		assertFalse(new File(wt.getWorkTree(), "a.txt").exists());
		assertFalse(new File(wt.getGitDir(), "index").exists());
	}

	@Test
	public void locksWorktree() throws Exception {
		Worktree wt = git.worktreeAdd().setPath(newPath("wt")).setLock(true)
				.setLockReason("on a USB stick").call();

		assertTrue(wt.isLocked());
		assertEquals("on a USB stick", wt.getLockReason());
	}

	@Test
	public void unlocksWhenDone() throws Exception {
		Worktree wt = git.worktreeAdd().setPath(newPath("wt")).call();

		assertFalse(new File(wt.getGitDir(), "locked").exists());
	}

	@Test
	public void refusesNonEmptyDirectory() throws Exception {
		File path = newPath("wt");
		FileUtils.mkdirs(path);
		File file = new File(path, "file");
		FileUtils.createNewFile(file);

		assertThrows(WorktreeException.class,
				() -> git.worktreeAdd().setPath(path).call());
		assertTrue(file.exists());
	}

	@Test
	public void usesEmptyDirectory() throws Exception {
		File path = newPath("wt");
		FileUtils.mkdirs(path);

		Worktree wt = git.worktreeAdd().setPath(path).call();

		assertTrue(new File(wt.getWorkTree(), "a.txt").isFile());
	}

	@Test
	public void makesNamesUnique() throws Exception {
		File dir = createTempDirectory("other");
		Worktree first = git.worktreeAdd().setPath(newPath("wt")).call();
		Worktree other = git.worktreeAdd().setPath(new File(dir, "wt")).call();
		Worktree named = git.worktreeAdd().setPath(newPath("x y"))
				.setName("my worktree").call();

		assertEquals("wt", first.getName());
		assertEquals("wt1", other.getName());
		assertEquals("my-worktree", named.getName());
	}

	@Test
	public void refusesRegisteredMissingWorktreeUnlessForced()
			throws Exception {
		File path = newPath("wt");
		git.worktreeAdd().setPath(path).call();
		FileUtils.delete(path, FileUtils.RECURSIVE);

		assertThrows(WorktreeException.class,
				() -> git.worktreeAdd().setPath(path).call());

		Worktree wt = git.worktreeAdd().setPath(path).setForce(true).call();
		assertEquals("wt", wt.getName());
		assertEquals(2, git.worktreeList().call().size());
	}

	@Test
	public void commitInWorktreeUpdatesSharedBranch() throws Exception {
		Worktree wt = git.worktreeAdd().setPath(newPath("wt"))
				.setBranch("feature").setCreateBranch(true).call();

		RevCommit commit;
		try (Repository repo = wt.openRepository(); Git wtGit = new Git(repo)) {
			JGitTestUtil.write(new File(wt.getWorkTree(), "c.txt"), "c");
			wtGit.add().addFilepattern("c.txt").call();
			commit = wtGit.commit().setMessage("in worktree").call();
			assertEquals(commit, repo.getRefDatabase().getReflogReader(HEAD)
					.getLastEntry().getNewId());
		}

		Ref feature = db.exactRef("refs/heads/feature");
		assertNotNull(feature);
		assertEquals(commit, feature.getObjectId());
		assertEquals(second, db.resolve(HEAD));
	}

	private File newPath(String name) {
		return new File(worktreesRoot, name);
	}

	private static void assertClean(Worktree wt) throws Exception {
		try (Repository repo = wt.openRepository(); Git wtGit = new Git(repo)) {
			assertTrue(wtGit.status().call().isClean());
			assertEquals(wt.getHead(), repo.resolve(Constants.HEAD));
		}
	}

}
