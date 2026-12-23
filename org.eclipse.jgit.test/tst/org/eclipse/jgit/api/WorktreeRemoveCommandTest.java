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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import org.eclipse.jgit.junit.JGitTestUtil;
import org.eclipse.jgit.lib.Repository;

import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.util.FileUtils;
import org.junit.Before;
import org.junit.Test;

public class WorktreeRemoveCommandTest extends RepositoryTestCase {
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
	public void removesCleanWorktree() throws Exception {
		Worktree wt = add("wt");
		writeIgnored(wt);

		git.worktreeRemove().setPath(wt.getWorkTree()).call();

		assertFalse(wt.getWorkTree().exists());
		assertFalse(wt.getGitDir().exists());
		assertEquals(1, git.worktreeList().call().size());
	}

	@Test
	public void refusesWorktreeWithChangesUnlessForced() throws Exception {
		Worktree wt = add("wt");
		JGitTestUtil.write(new File(wt.getWorkTree(), "untracked.txt"), "u");

		assertThrows(WorktreeException.class,
				() -> git.worktreeRemove().setPath(wt.getWorkTree()).call());
		assertTrue(wt.getWorkTree().exists());

		git.worktreeRemove().setPath(wt.getWorkTree()).setForce(true).call();
		assertFalse(wt.getWorkTree().exists());
	}

	@Test
	public void refusesLockedWorktree() throws Exception {
		Worktree wt = add("wt");
		git.worktreeLock().setPath(wt.getWorkTree()).call();

		assertThrows(WorktreeException.class, () -> git.worktreeRemove()
				.setPath(wt.getWorkTree()).setForce(true).call());
		assertTrue(wt.getGitDir().exists());
	}

	@Test
	public void refusesMainWorktree() throws Exception {
		assertThrows(WorktreeException.class,
				() -> git.worktreeRemove().setPath(db.getWorkTree()).call());
	}

	@Test
	public void refusesOwnWorktree() throws Exception {
		Worktree wt = add("wt");
		try (Repository repo = wt.openRepository(); Git wtGit = new Git(repo)) {
			assertThrows(WorktreeException.class, () -> wtGit.worktreeRemove()
					.setPath(wt.getWorkTree()).call());
		}
	}

	@Test
	public void removesMissingWorktreeOnlyWithForce() throws Exception {
		Worktree wt = add("wt");
		FileUtils.delete(wt.getWorkTree(), FileUtils.RECURSIVE);

		assertThrows(WorktreeException.class,
				() -> git.worktreeRemove().setPath(wt.getWorkTree()).call());

		git.worktreeRemove().setPath(wt.getWorkTree()).setForce(true).call();
		assertFalse(wt.getGitDir().exists());
	}

	private void writeIgnored(Worktree wt) throws Exception {
		JGitTestUtil.write(new File(wt.getWorkTree(), "ignored.log"),
				"ignored");
		File exclude = new File(db.getCommonDirectory(), "info/exclude");
		FileUtils.mkdirs(exclude.getParentFile(), true);
		JGitTestUtil.write(exclude, "*.log\n");
	}

	private Worktree add(String name) throws Exception {
		return git.worktreeAdd().setPath(new File(worktreesRoot, name)).call();
	}
}
