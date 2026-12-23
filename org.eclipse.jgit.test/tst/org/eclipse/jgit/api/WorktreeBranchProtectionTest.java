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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;

import java.io.File;
import org.eclipse.jgit.api.errors.BranchCheckedOutException;
import org.eclipse.jgit.api.errors.CannotDeleteCurrentBranchException;
import org.eclipse.jgit.lib.Repository;

import org.eclipse.jgit.junit.RepositoryTestCase;
import org.junit.Before;
import org.junit.Test;

public class WorktreeBranchProtectionTest extends RepositoryTestCase {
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
	public void checkoutRefusesBranchOfOtherWorktree() throws Exception {
		git.branchCreate().setName("topic").call();
		Worktree wt = git.worktreeAdd().setPath(new File(worktreesRoot, "wt"))
				.setBranch("topic").call();

		BranchCheckedOutException e = assertThrows(
				BranchCheckedOutException.class,
				() -> git.checkout().setName("topic").call());
		assertEquals("refs/heads/topic", e.getBranch());
		assertEquals(wt.getWorkTree(), e.getWorkTree());
		assertEquals("refs/heads/master", db.getFullBranch());

		git.checkout().setName("topic").setIgnoreOtherWorktrees(true).call();
		assertEquals("refs/heads/topic", db.getFullBranch());
	}

	@Test
	public void checkoutInLinkedWorktreeRefusesBranchOfMain() throws Exception {
		Worktree wt = add("wt");
		try (Repository repo = wt.openRepository(); Git wtGit = new Git(repo)) {
			assertThrows(BranchCheckedOutException.class,
					() -> wtGit.checkout().setName("master").call());
			wtGit.checkout().setName("other").setCreateBranch(true).call();
			assertEquals("refs/heads/other", repo.getFullBranch());
		}
	}

	@Test
	public void checkoutOfCurrentBranchIsAllowed() throws Exception {
		add("wt");

		git.checkout().setName("master").call();

		assertEquals("refs/heads/master", db.getFullBranch());
	}

	@Test
	public void deleteRefusesBranchOfOtherWorktree() throws Exception {
		git.branchCreate().setName("topic").call();
		git.worktreeAdd().setPath(new File(worktreesRoot, "wt"))
				.setBranch("topic").call();

		assertThrows(CannotDeleteCurrentBranchException.class, () -> git
				.branchDelete().setBranchNames("topic").setForce(true).call());
		assertNotNull(db.exactRef("refs/heads/topic"));
	}

	@Test
	public void renameUpdatesHeadOfOtherWorktree() throws Exception {
		git.branchCreate().setName("topic").call();
		Worktree wt = git.worktreeAdd().setPath(new File(worktreesRoot, "wt"))
				.setBranch("topic").call();

		git.branchRename().setOldName("topic").setNewName("renamed").call();

		try (Repository repo = wt.openRepository()) {
			assertEquals("refs/heads/renamed", repo.getFullBranch());
		}
		assertEquals("refs/heads/master", db.getFullBranch());
	}

	private Worktree add(String name) throws Exception {
		return git.worktreeAdd().setPath(new File(worktreesRoot, name)).call();
	}
}
