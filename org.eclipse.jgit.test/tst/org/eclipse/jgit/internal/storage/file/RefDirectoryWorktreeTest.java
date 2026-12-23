/*
 * Copyright (C) 2026, vogella GmbH and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.storage.file;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.ReflogEntry;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.util.FileUtils;
import org.junit.Test;

public class RefDirectoryWorktreeTest extends RepositoryTestCase {

	@Test
	public void headReflogAndPseudoRefsBelongToLinkedWorktree()
			throws Exception {
		RevCommit initial;
		try (Git git = new Git(db)) {
			initial = git.commit().setMessage("initial").call();
		}
		List<ReflogEntry> mainLog = db.getRefDatabase()
				.getReflogReader(Constants.HEAD).getReverseEntries();
		File gitDir = new File(
				new File(db.getCommonDirectory(), Worktrees.WORKTREES), "wt");
		File workTree = createTempDirectory("wt");

		try (Repository linked = createLinkedWorktree(gitDir, workTree,
				initial.name())) {
			RevCommit commit;
			try (Git git = new Git(linked)) {
				commit = git.commit().setMessage("in worktree").call();
			}
			RefUpdate orig = linked.updateRef("ORIG_HEAD");
			orig.setNewObjectId(initial);
			orig.forceUpdate();

			List<ReflogEntry> log = linked.getRefDatabase()
					.getReflogReader(Constants.HEAD).getReverseEntries();
			assertEquals(commit, log.get(0).getNewId());
			assertTrue(new File(gitDir, "logs/HEAD").isFile());
			assertTrue(new File(gitDir, "ORIG_HEAD").isFile());
			assertEquals(initial, linked.exactRef("ORIG_HEAD").getObjectId());
		}

		assertEquals(mainLog.size(), db.getRefDatabase()
				.getReflogReader(Constants.HEAD).getReverseEntries().size());
		assertFalse(new File(db.getDirectory(), "ORIG_HEAD").exists());
		assertNull(db.exactRef("ORIG_HEAD"));
	}

	private Repository createLinkedWorktree(File gitDir, File workTree,
			String head) throws Exception {
		FileUtils.mkdirs(gitDir, true);
		File dotGit = new File(workTree, Constants.DOT_GIT);
		Files.writeString(dotGit.toPath(),
				"gitdir: " + gitDir.getAbsolutePath() + '\n', UTF_8);
		Files.writeString(new File(gitDir, Constants.HEAD).toPath(),
				head + '\n', UTF_8);
		Files.writeString(new File(gitDir, Constants.COMMONDIR_FILE).toPath(),
				"../..\n", UTF_8);
		Files.writeString(new File(gitDir, Constants.GITDIR_FILE).toPath(),
				dotGit.getAbsolutePath() + '\n', UTF_8);
		return new FileRepositoryBuilder().setGitDir(gitDir)
				.setWorkTree(workTree).build();
	}
}
