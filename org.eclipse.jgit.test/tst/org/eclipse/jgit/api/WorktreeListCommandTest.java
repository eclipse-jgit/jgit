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

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;

import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.util.FileUtils;
import org.junit.Before;
import org.junit.Test;

public class WorktreeListCommandTest extends RepositoryTestCase {
	private Git git;

	private RevCommit initial;

	@Override
	@Before
	public void setUp() throws Exception {
		super.setUp();
		git = new Git(db);
		initial = git.commit().setMessage("initial").call();
	}

	@Test
	public void listsMainWorktree() throws Exception {
		List<Worktree> worktrees = git.worktreeList().call();

		assertEquals(1, worktrees.size());
		Worktree main = worktrees.get(0);
		assertTrue(main.isMain());
		assertNull(main.getName());
		assertFalse(main.isBare());
		assertEquals(db.getWorkTree(), main.getWorkTree());
		assertEquals(db.getDirectory(), main.getGitDir());
		assertEquals("refs/heads/master", main.getBranch());
		assertEquals(initial, main.getHead());
		assertFalse(main.isLocked());
		assertFalse(main.isPrunable());
	}

	@Test
	public void listsLinkedWorktreesSortedByName() throws Exception {
		File b = addWorktree(db, "b", initial.name(), false);
		File a = addWorktree(db, "a", "ref: refs/heads/topic", false);

		List<Worktree> worktrees = git.worktreeList().call();

		assertEquals(3, worktrees.size());
		assertTrue(worktrees.get(0).isMain());
		Worktree wtA = worktrees.get(1);
		assertEquals("a", wtA.getName());
		assertEquals(a, wtA.getWorkTree());
		assertEquals("refs/heads/topic", wtA.getBranch());
		assertNull("unborn branch", wtA.getHead());
		Worktree wtB = worktrees.get(2);
		assertEquals("b", wtB.getName());
		assertEquals(b, wtB.getWorkTree());
		assertTrue(wtB.isDetached());
		assertEquals(initial, wtB.getHead());
	}

	@Test
	public void resolvesRelativeGitdir() throws Exception {
		File wt = addWorktree(db, "rel", initial.name(), true);

		Worktree linked = git.worktreeList().call().get(1);

		assertEquals(wt.getCanonicalFile(), linked.getWorkTree());
		assertFalse(linked.isPrunable());
	}

	@Test
	public void reportsLock() throws Exception {
		addWorktree(db, "wt", initial.name(), false);
		File gitDir = gitDir(db, "wt");
		Files.writeString(new File(gitDir, "locked").toPath(),
				"on a USB stick\n", UTF_8);

		Worktree linked = git.worktreeList().call().get(1);

		assertTrue(linked.isLocked());
		assertEquals("on a USB stick", linked.getLockReason());
	}

	@Test
	public void reportsDeletedWorktreeAsPrunable() throws Exception {
		File wt = addWorktree(db, "wt", initial.name(), false);
		FileUtils.delete(wt, FileUtils.RECURSIVE);

		Worktree linked = git.worktreeList().call().get(1);

		assertTrue(linked.isPrunable());
		assertEquals("gitdir file points to non-existent location",
				linked.getPrunableReason());
	}

	@Test
	public void deletedWorktreeWithRecentIndexIsNotPrunableBeforeExpiry()
			throws Exception {
		File wt = addWorktree(db, "wt", initial.name(), false);
		Files.writeString(new File(gitDir(db, "wt"), "index").toPath(), "",
				UTF_8);
		FileUtils.delete(wt, FileUtils.RECURSIVE);

		Worktree linked = git.worktreeList()
				.setExpire(Instant.now().minusSeconds(3600)).call().get(1);

		assertFalse(linked.isPrunable());
	}

	@Test
	public void lockedWorktreeIsNotPrunable() throws Exception {
		File wt = addWorktree(db, "wt", initial.name(), false);
		Files.writeString(new File(gitDir(db, "wt"), "locked").toPath(), "",
				UTF_8);
		FileUtils.delete(wt, FileUtils.RECURSIVE);

		Worktree linked = git.worktreeList().call().get(1);

		assertTrue(linked.isLocked());
		assertEquals("", linked.getLockReason());
		assertFalse(linked.isPrunable());
	}

	@Test
	public void listsFromLinkedWorktree() throws Exception {
		addWorktree(db, "wt", initial.name(), false);
		Worktree linked = git.worktreeList().call().get(1);

		try (Repository repo = linked.openRepository();
				Git linkedGit = new Git(repo)) {
			assertEquals(initial, repo.resolve(Constants.HEAD));
			List<Worktree> worktrees = linkedGit.worktreeList().call();
			assertEquals(2, worktrees.size());
			assertEquals(db.getWorkTree(), worktrees.get(0).getWorkTree());
			assertEquals("refs/heads/master", worktrees.get(0).getBranch());
			assertEquals("wt", worktrees.get(1).getName());
		}
	}

	@Test
	public void listsBareMainWorktree() throws Exception {
		Repository bare = createBareRepository();
		addWorktree(bare, "wt", initial.name(), false);

		try (Git bareGit = new Git(bare)) {
			List<Worktree> worktrees = bareGit.worktreeList().call();
			assertEquals(2, worktrees.size());
			assertTrue(worktrees.get(0).isBare());
			assertNull(worktrees.get(0).getWorkTree());
			assertEquals("wt", worktrees.get(1).getName());
		}
	}

	private static File gitDir(Repository repo, String name) {
		return new File(new File(repo.getCommonDirectory(), "worktrees"), name);
	}

	/** Create the files C Git creates for a linked worktree. */
	private File addWorktree(Repository repo, String name, String head,
			boolean relative) throws IOException {
		File gitDir = gitDir(repo, name);
		FileUtils.mkdirs(gitDir, true);
		File workTree = new File(
				repo.getCommonDirectory().getParentFile().getParentFile(),
				"wt-" + getClass().getSimpleName() + '-' + name);
		FileUtils.mkdirs(workTree, true);
		File dotGit = new File(workTree, Constants.DOT_GIT);
		String toGitDir = relative
				? workTree.toPath().relativize(gitDir.toPath()).toString()
				: gitDir.getAbsolutePath();
		String toDotGit = relative
				? gitDir.toPath().relativize(dotGit.toPath()).toString()
				: dotGit.getAbsolutePath();
		Files.writeString(dotGit.toPath(), "gitdir: " + toGitDir + '\n', UTF_8);
		Files.writeString(new File(gitDir, Constants.HEAD).toPath(),
				head + '\n', UTF_8);
		Files.writeString(new File(gitDir, Constants.COMMONDIR_FILE).toPath(),
				"../..\n", UTF_8);
		Files.writeString(new File(gitDir, Constants.GITDIR_FILE).toPath(),
				toDotGit + '\n', UTF_8);
		return workTree;
	}
}
