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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;

import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheBuilder;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.revwalk.RevBlob;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.util.FileUtils;
import org.junit.Test;

public class GcWorktreeTest extends GcTestCase {

	@Test
	public void detachedHeadOfLinkedWorktreeIsKept() throws Exception {
		tr.branch("master").commit().add("a", "a").create();
		RevCommit detached = tr.commit().add("b", "b").create();
		RevCommit garbage = tr.commit().add("c", "c").create();
		RevBlob blobOfDetached = tr.blob("b");
		addLinkedWorktree("wt", detached.name());

		gcNow(repo);

		assertTrue(repo.getObjectDatabase().has(detached));
		assertTrue(repo.getObjectDatabase().has(blobOfDetached));
		assertFalse(repo.getObjectDatabase().has(garbage));
	}

	@Test
	public void indexOfLinkedWorktreeIsKept() throws Exception {
		RevCommit master = tr.branch("master").commit().add("a", "a").create();
		RevBlob staged = tr.blob("staged");
		File gitDir = addLinkedWorktree("wt",
				"ref: " + Constants.R_HEADS + "master");
		DirCache index = DirCache.lock(new File(gitDir, "index"), repo.getFS());
		DirCacheBuilder builder = index.builder();
		addEntry(builder, "a", tr.get(master.getTree(), "a"));
		addEntry(builder, "s", staged);
		builder.commit();

		gcNow(repo);

		assertTrue(repo.getObjectDatabase().has(staged));
	}

	@Test
	public void reflogOfLinkedWorktreeHeadIsKept() throws Exception {
		tr.branch("master").commit().add("a", "a").create();
		RevCommit previous = tr.commit().add("b", "b").create();
		File gitDir = addLinkedWorktree("wt",
				"ref: " + Constants.R_HEADS + "master");
		File log = new File(gitDir, "logs/HEAD");
		FileUtils.mkdirs(log.getParentFile());
		Files.writeString(log.toPath(), ObjectId.zeroId().name() + ' '
				+ previous.name()
				+ " A U Thor <author@example.com> 1700000000 +0000\tcheckout: moving to b\n",
				UTF_8);

		gcNow(repo);

		assertTrue(repo.getObjectDatabase().has(previous));
	}

	@Test
	public void reflogOfUnbornLinkedWorktreeHeadIsKept() throws Exception {
		tr.branch("master").commit().add("a", "a").create();
		RevCommit previous = tr.commit().add("b", "b").create();
		File gitDir = addLinkedWorktree("wt",
				"ref: " + Constants.R_HEADS + "orphan");
		File log = new File(gitDir, "logs/HEAD");
		FileUtils.mkdirs(log.getParentFile());
		Files.writeString(log.toPath(), ObjectId.zeroId().name() + ' '
				+ previous.name()
				+ " A U Thor <author@example.com> 1700000000 +0000\tcheckout: moving to b\n",
				UTF_8);

		gcNow(repo);

		assertTrue(repo.getObjectDatabase().has(previous));
	}

	@Test
	public void perWorktreeRefOfLinkedWorktreeIsKept() throws Exception {
		tr.branch("master").commit().add("a", "a").create();
		RevCommit bisected = tr.commit().add("b", "b").create();
		RevCommit garbage = tr.commit().add("c", "c").create();
		File gitDir = addLinkedWorktree("wt",
				"ref: " + Constants.R_HEADS + "master");
		File ref = new File(gitDir, "refs/bisect/good-1");
		FileUtils.mkdirs(ref.getParentFile());
		Files.writeString(ref.toPath(), bisected.name() + '\n', UTF_8);

		gcNow(repo);

		assertTrue(repo.getObjectDatabase().has(bisected));
		assertFalse(repo.getObjectDatabase().has(garbage));
	}

	@Test
	public void gcInLinkedWorktreeKeepsDetachedHeadOfMainWorktree()
			throws Exception {
		tr.branch("master").commit().add("a", "a").create();
		RevCommit detached = tr.commit().add("b", "b").create();
		RevCommit garbage = tr.commit().add("c", "c").create();
		RefUpdate u = repo.updateRef(Constants.HEAD, true);
		u.setNewObjectId(detached);
		u.forceUpdate();
		File gitDir = addLinkedWorktree("wt",
				"ref: " + Constants.R_HEADS + "master");

		try (FileRepository linked = (FileRepository) new FileRepositoryBuilder()
				.setGitDir(gitDir).build()) {
			gcNow(linked);

			assertTrue(linked.getObjectDatabase().has(detached));
			assertFalse(linked.getObjectDatabase().has(garbage));
		}
	}

	private File addLinkedWorktree(String name, String head)
			throws IOException {
		File gitDir = new File(
				new File(repo.getCommonDirectory(), Worktrees.WORKTREES), name);
		FileUtils.mkdirs(gitDir);
		File workTree = new File(repo.getWorkTree().getParentFile(), name);
		FileUtils.mkdirs(workTree);
		File dotGit = new File(workTree, Constants.DOT_GIT);
		Files.writeString(dotGit.toPath(),
				"gitdir: " + gitDir.getAbsolutePath() + '\n', UTF_8);
		Files.writeString(new File(gitDir, Constants.HEAD).toPath(),
				head + '\n', UTF_8);
		Files.writeString(new File(gitDir, Constants.COMMONDIR_FILE).toPath(),
				"../..\n", UTF_8);
		Files.writeString(new File(gitDir, Constants.GITDIR_FILE).toPath(),
				dotGit.getAbsolutePath() + '\n', UTF_8);
		return gitDir;
	}

	private static void addEntry(DirCacheBuilder builder, String path,
			ObjectId id) {
		DirCacheEntry entry = new DirCacheEntry(path);
		entry.setFileMode(FileMode.REGULAR_FILE);
		entry.setObjectId(id);
		builder.add(entry);
	}

	private static void gcNow(FileRepository repository) throws Exception {
		GC collector = new GC(repository);
		collector.setExpireAge(Duration.ZERO);
		fsTick();
		collector.gc().get();
	}
}
