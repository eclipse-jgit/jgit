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

import java.io.File;
import java.io.IOException;
import java.text.MessageFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.api.errors.BranchCheckedOutException;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.internal.storage.file.Worktrees;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.util.IO;
import org.eclipse.jgit.util.RawParseUtils;

/**
 * Lists the worktrees of a repository, like {@code git worktree list}.
 * <p>
 * The main worktree comes first, followed by the linked worktrees sorted by
 * name.
 *
 * @see <a href="https://git-scm.com/docs/git-worktree">Git documentation about
 *      worktree</a>
 * @since 8.1
 */
public class WorktreeListCommand extends GitCommand<List<Worktree>> {
	private static final String LOCKED = "locked"; //$NON-NLS-1$

	private static final String SYMREF = "ref: "; //$NON-NLS-1$

	private Instant expire;

	/**
	 * Create a command listing the worktrees of a repository.
	 *
	 * @param repo
	 *            the repository
	 */
	protected WorktreeListCommand(Repository repo) {
		super(repo);
	}

	/**
	 * Report a linked worktree whose working directory is missing as prunable
	 * only if its index is older than the given time.
	 *
	 * @param expire
	 *            the time, or {@code null} to report every such worktree as
	 *            prunable
	 * @return {@code this}
	 */
	public WorktreeListCommand setExpire(@Nullable Instant expire) {
		checkCallable();
		this.expire = expire;
		return this;
	}

	@Override
	public List<Worktree> call() throws GitAPIException {
		checkCallable();
		setCallable(false);
		try {
			return list(repo, expire);
		} catch (IOException e) {
			throw new JGitInternalException(e.getMessage(), e);
		}
	}

	static List<Worktree> list(Repository repo, @Nullable Instant expire)
			throws IOException {
		File commonDir = repo.getCommonDirectory();
		List<File> linked = Worktrees.linkedGitDirs(commonDir);
		List<Worktree> result = new ArrayList<>(linked.size() + 1);
		result.add(readMain(repo, commonDir));
		for (File gitDir : linked) {
			result.add(readLinked(repo, gitDir, expire));
		}
		return result;
	}

	private static Worktree readMain(Repository repo, File commonDir)
			throws IOException {
		File workTree;
		if (repo.getDirectory().getCanonicalFile()
				.equals(commonDir.getCanonicalFile())) {
			workTree = repo.isBare() ? null : repo.getWorkTree();
		} else {
			FileRepositoryBuilder builder = new FileRepositoryBuilder()
					.setFS(repo.getFS()).setGitDir(commonDir).setup();
			workTree = builder.isBare() ? null : builder.getWorkTree();
		}
		String head = Worktrees.readHead(commonDir);
		return new Worktree(null, commonDir, workTree, workTree == null,
				branchOf(head), resolve(repo, head), null, null);
	}

	private static Worktree readLinked(Repository repo, File gitDir,
			@Nullable Instant expire) throws IOException {
		File dotGit = Worktrees.readGitdirFile(gitDir);
		String head = Worktrees.readHead(gitDir);
		String lockReason = readLockReason(gitDir);
		String prunableReason = lockReason == null
				? prunableReason(repo, gitDir, dotGit, expire)
				: null;
		return new Worktree(gitDir.getName(), gitDir,
				dotGit != null ? dotGit.getParentFile() : null, false,
				branchOf(head), resolve(repo, head), lockReason,
				prunableReason);
	}

	@Nullable
	private static String readLockReason(File gitDir) throws IOException {
		File locked = new File(gitDir, LOCKED);
		if (!locked.isFile()) {
			return null;
		}
		return RawParseUtils.decode(IO.readFully(locked)).trim();
	}

	@Nullable
	private static String prunableReason(Repository repo, File gitDir,
			@Nullable File dotGit, @Nullable Instant expire) {
		if (!new File(gitDir, Constants.GITDIR_FILE).isFile()) {
			return JGitText.get().worktreeGitdirFileMissing;
		}
		if (dotGit == null) {
			return JGitText.get().worktreeGitdirFileInvalid;
		}
		if (dotGit.exists()) {
			return null;
		}
		// Like C Git, use the index to tell a recently used worktree on a
		// temporarily unavailable drive from a deleted one.
		File index = new File(gitDir, "index"); //$NON-NLS-1$
		if (expire == null || !index.exists()
				|| !repo.getFS().lastModifiedInstant(index).isAfter(expire)) {
			return JGitText.get().worktreeGitdirPointsToNonExistentLocation;
		}
		return null;
	}

	@Nullable
	private static String branchOf(@Nullable String head) {
		if (head == null || !head.startsWith(SYMREF)) {
			return null;
		}
		return head.substring(SYMREF.length()).trim();
	}

	@Nullable
	private static ObjectId resolve(Repository repo, @Nullable String head)
			throws IOException {
		if (head == null) {
			return null;
		}
		String branch = branchOf(head);
		if (branch != null) {
			Ref ref = repo.exactRef(branch);
			return ref != null ? ref.getObjectId() : null;
		}
		return ObjectId.isId(head) ? ObjectId.fromString(head) : null;
	}

	/**
	 * Find the worktree that has a branch checked out.
	 *
	 * @param repo
	 *            the repository
	 * @param branch
	 *            full name of the branch
	 * @param excludeCurrent
	 *            whether to ignore the worktree of {@code repo}
	 * @return the worktree, or {@code null} if none has the branch checked out
	 * @throws IOException
	 *             if the worktrees cannot be read
	 */
	@Nullable
	static Worktree findWorktreeWithBranch(Repository repo, String branch,
			boolean excludeCurrent) throws IOException {
		File current = repo.getDirectory().getCanonicalFile();
		for (Worktree wt : list(repo, null)) {
			if (branch.equals(wt.getBranch()) && !wt.isBare()
					&& !(excludeCurrent && wt.getGitDir().getCanonicalFile()
							.equals(current))) {
				return wt;
			}
		}
		return null;
	}

	/**
	 * Find the other worktrees that have a branch checked out.
	 *
	 * @param repo
	 *            the repository
	 * @param branch
	 *            full name of the branch
	 * @return the worktrees other than the one of {@code repo}
	 * @throws IOException
	 *             if the worktrees cannot be read
	 */
	static List<Worktree> otherWorktreesWithBranch(Repository repo,
			String branch) throws IOException {
		File gitDir = repo.getDirectory();
		if (gitDir == null || (gitDir.equals(repo.getCommonDirectory())
				&& !new File(gitDir, Worktrees.WORKTREES).isDirectory())) {
			return Collections.emptyList();
		}
		File current = gitDir.getCanonicalFile();
		List<Worktree> result = new ArrayList<>();
		for (Worktree wt : list(repo, null)) {
			if (branch.equals(wt.getBranch()) && !wt.isBare()
					&& !wt.getGitDir().getCanonicalFile().equals(current)) {
				result.add(wt);
			}
		}
		return result;
	}

	/**
	 * Throw if another worktree has a branch checked out.
	 *
	 * @param repo
	 *            the repository
	 * @param branch
	 *            full name of the branch
	 * @throws BranchCheckedOutException
	 *             if another worktree has the branch checked out
	 * @throws IOException
	 *             if the worktrees cannot be read
	 */
	static void checkNotCheckedOutElsewhere(Repository repo, String branch)
			throws BranchCheckedOutException, IOException {
		List<Worktree> others = otherWorktreesWithBranch(repo, branch);
		if (!others.isEmpty()) {
			File workTree = others.get(0).getWorkTree();
			throw new BranchCheckedOutException(MessageFormat.format(
					JGitText.get().worktreeBranchCheckedOut, branch, workTree),
					branch, workTree);
		}
	}

	/**
	 * Find a linked worktree by its working directory.
	 *
	 * @param repo
	 *            the repository
	 * @param path
	 *            the working directory of the worktree
	 * @return the worktree
	 * @throws WorktreeException
	 *             if {@code path} is the main worktree or not a worktree of the
	 *             repository
	 * @throws IOException
	 *             if the worktrees cannot be read
	 */
	static Worktree findLinked(Repository repo, File path)
			throws WorktreeException, IOException {
		File canonical = path.getCanonicalFile();
		for (Worktree wt : list(repo, null)) {
			File workTree = wt.getWorkTree();
			if (workTree != null
					&& workTree.getCanonicalFile().equals(canonical)) {
				if (wt.isMain()) {
					throw new WorktreeException(MessageFormat
							.format(JGitText.get().worktreeIsMain, path));
				}
				return wt;
			}
		}
		throw new WorktreeException(
				MessageFormat.format(JGitText.get().worktreeNotFound, path));
	}
}