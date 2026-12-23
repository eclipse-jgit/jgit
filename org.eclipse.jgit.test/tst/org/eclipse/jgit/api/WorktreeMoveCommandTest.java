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
import org.eclipse.jgit.lib.Repository;

import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.junit.Before;
import org.junit.Test;

public class WorktreeMoveCommandTest extends RepositoryTestCase {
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
	public void movesWorktree() throws Exception {
		Worktree wt = add("wt");
		File destination = new File(worktreesRoot, "sub/moved");

		Worktree moved = git.worktreeMove().setPath(wt.getWorkTree())
				.setDestination(destination).call();

		assertEquals("wt", moved.getName());
		assertEquals(destination.getCanonicalFile(), moved.getWorkTree());
		assertFalse(wt.getWorkTree().exists());
		assertTrue(new File(destination, "a.txt").isFile());
		try (Repository repo = moved.openRepository();
				Git wtGit = new Git(repo)) {
			assertTrue(wtGit.status().call().isClean());
		}
	}

	@Test
	public void refusesExistingDestination() throws Exception {
		Worktree wt = add("wt");
		Worktree other = add("other");

		assertThrows(WorktreeException.class,
				() -> git.worktreeMove().setPath(wt.getWorkTree())
						.setDestination(other.getWorkTree()).call());
	}

	@Test
	public void refusesLockedWorktree() throws Exception {
		Worktree wt = add("wt");
		git.worktreeLock().setPath(wt.getWorkTree()).call();

		assertThrows(WorktreeException.class,
				() -> git.worktreeMove().setPath(wt.getWorkTree())
						.setDestination(new File(worktreesRoot, "moved"))
						.call());
	}

	@Test
	public void refusesMainWorktree() throws Exception {
		assertThrows(WorktreeException.class,
				() -> git.worktreeMove().setPath(db.getWorkTree())
						.setDestination(new File(worktreesRoot, "moved"))
						.call());
	}

	private Worktree add(String name) throws Exception {
		return git.worktreeAdd().setPath(new File(worktreesRoot, name)).call();
	}
}
