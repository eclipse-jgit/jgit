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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.time.Instant;
import java.util.List;

import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.util.FileUtils;
import org.junit.Before;
import org.junit.Test;

public class WorktreePruneCommandTest extends RepositoryTestCase {
	private Git git;

	private File worktreesRoot;

	@Override
	@Before
	public void setUp() throws Exception {
		super.setUp();
		git = new Git(db);
		writeTrashFile("a.txt", "a");
		git.add().addFilepattern("a.txt").call();
		git.commit().setMessage("initial").call();
		worktreesRoot = createTempDirectory("worktrees");
	}

	@Test
	public void prunesDeletedWorktree() throws Exception {
		Worktree kept = add("kept");
		Worktree deleted = add("deleted");
		FileUtils.delete(deleted.getWorkTree(), FileUtils.RECURSIVE);

		List<Worktree> pruned = git.worktreePrune().call();

		assertEquals(1, pruned.size());
		assertEquals("deleted", pruned.get(0).getName());
		assertFalse(deleted.getGitDir().exists());
		assertTrue(kept.getGitDir().exists());
		assertEquals(2, git.worktreeList().call().size());
	}

	@Test
	public void dryRunOnlyReports() throws Exception {
		Worktree deleted = add("deleted");
		FileUtils.delete(deleted.getWorkTree(), FileUtils.RECURSIVE);

		List<Worktree> pruned = git.worktreePrune().setDryRun(true).call();

		assertEquals(1, pruned.size());
		assertTrue(deleted.getGitDir().exists());
	}

	@Test
	public void keepsLockedWorktree() throws Exception {
		Worktree wt = add("wt");
		git.worktreeLock().setPath(wt.getWorkTree()).call();
		FileUtils.delete(wt.getWorkTree(), FileUtils.RECURSIVE);

		assertTrue(git.worktreePrune().call().isEmpty());
		assertTrue(wt.getGitDir().exists());
	}

	@Test
	public void keepsRecentlyUsedWorktreeBeforeExpiry() throws Exception {
		Worktree wt = add("wt");
		FileUtils.delete(wt.getWorkTree(), FileUtils.RECURSIVE);

		assertTrue(git.worktreePrune()
				.setExpire(Instant.now().minusSeconds(3600)).call().isEmpty());
		assertEquals(1, git.worktreePrune().call().size());
	}

	@Test
	public void removesEmptyWorktreesDirectory() throws Exception {
		Worktree wt = add("wt");
		FileUtils.delete(wt.getWorkTree(), FileUtils.RECURSIVE);

		git.worktreePrune().call();

		assertFalse(new File(db.getCommonDirectory(), "worktrees").exists());
	}

	private Worktree add(String name) throws Exception {
		return git.worktreeAdd().setPath(new File(worktreesRoot, name)).call();
	}
}
