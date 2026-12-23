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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;

import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.junit.Before;
import org.junit.Test;

public class WorktreeLockCommandTest extends RepositoryTestCase {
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
	public void locksAndUnlocks() throws Exception {
		Worktree wt = add("wt");

		Worktree locked = git.worktreeLock().setPath(wt.getWorkTree())
				.setReason("on a USB stick").call();
		assertTrue(locked.isLocked());
		assertEquals("on a USB stick", locked.getLockReason());

		Worktree unlocked = git.worktreeUnlock().setPath(wt.getWorkTree())
				.call();
		assertFalse(unlocked.isLocked());
		assertNull(unlocked.getLockReason());
	}

	@Test
	public void locksWithoutReason() throws Exception {
		Worktree wt = add("wt");

		Worktree locked = git.worktreeLock().setPath(wt.getWorkTree()).call();

		assertTrue(locked.isLocked());
		assertEquals("", locked.getLockReason());
	}

	@Test
	public void refusesToLockTwice() throws Exception {
		Worktree wt = add("wt");
		git.worktreeLock().setPath(wt.getWorkTree()).call();

		assertThrows(WorktreeException.class,
				() -> git.worktreeLock().setPath(wt.getWorkTree()).call());
	}

	@Test
	public void refusesToUnlockUnlocked() throws Exception {
		Worktree wt = add("wt");

		assertThrows(WorktreeException.class,
				() -> git.worktreeUnlock().setPath(wt.getWorkTree()).call());
	}

	@Test
	public void refusesMainWorktree() throws Exception {
		assertThrows(WorktreeException.class,
				() -> git.worktreeLock().setPath(db.getWorkTree()).call());
	}

	@Test
	public void refusesUnknownPath() throws Exception {
		assertThrows(WorktreeException.class, () -> git.worktreeLock()
				.setPath(new File(worktreesRoot, "unknown")).call());
	}

	private Worktree add(String name) throws Exception {
		return git.worktreeAdd().setPath(new File(worktreesRoot, name)).call();
	}
}
