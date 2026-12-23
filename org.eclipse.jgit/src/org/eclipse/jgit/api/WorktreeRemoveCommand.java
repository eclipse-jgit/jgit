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

import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.util.FileUtils;

/**
 * Removes a linked worktree, its working directory and its administrative
 * files, like {@code git worktree remove}.
 * <p>
 * Locked worktrees, worktrees with submodules and the worktree of the
 * repository the command runs on are refused. A worktree with modified or
 * untracked files is only removed with {@link #setForce(boolean)}; ignored
 * files are removed without it.
 *
 * @see <a href="https://git-scm.com/docs/git-worktree">Git documentation about
 *      worktree</a>
 * @since 8.1
 */
public class WorktreeRemoveCommand extends GitCommand<Worktree> {
	private File path;

	private boolean force;

	/**
	 * Create a command removing a worktree.
	 *
	 * @param repo
	 *            the repository
	 */
	protected WorktreeRemoveCommand(Repository repo) {
		super(repo);
	}

	/**
	 * Set the worktree to remove.
	 *
	 * @param path
	 *            the working directory of the worktree
	 * @return {@code this}
	 */
	public WorktreeRemoveCommand setPath(File path) {
		checkCallable();
		this.path = path;
		return this;
	}

	/**
	 * Remove the worktree even if it has modified or untracked files, or if its
	 * working directory is missing.
	 *
	 * @param force
	 *            whether to force
	 * @return {@code this}
	 */
	public WorktreeRemoveCommand setForce(boolean force) {
		checkCallable();
		this.force = force;
		return this;
	}

	/**
	 * {@inheritDoc}
	 *
	 * @return the removed worktree
	 */
	@Override
	public Worktree call() throws GitAPIException {
		checkCallable();
		setCallable(false);
		if (path == null) {
			throw new WorktreeException(JGitText.get().worktreePathRequired);
		}
		try {
			Worktree wt = WorktreeListCommand.findLinked(repo, path);
			checkCanMoveOrRemove(repo, wt, path);
			File workTree = wt.getWorkTree();
			if (workTree == null || !workTree.isDirectory()) {
				if (!force) {
					throw new WorktreeException(MessageFormat
							.format(JGitText.get().worktreeMissing, path));
				}
			} else {
				if (!force) {
					try (Repository wtRepo = wt.openRepository();
							Git git = new Git(wtRepo)) {
						if (!git.status().call().isClean()) {
							throw new WorktreeException(MessageFormat.format(
									JGitText.get().worktreeHasChanges, path));
						}
					}
				}
				FileUtils.delete(workTree, FileUtils.RECURSIVE);
			}
			FileUtils.delete(wt.getGitDir(), FileUtils.RECURSIVE);
			return wt;
		} catch (IOException e) {
			throw new JGitInternalException(e.getMessage(), e);
		}
	}

	static void checkCanMoveOrRemove(Repository repo, Worktree wt, File path)
			throws WorktreeException, IOException {
		if (wt.isLocked()) {
			throw new WorktreeException(
					MessageFormat.format(JGitText.get().worktreeLocked, path));
		}
		if (wt.getGitDir().getCanonicalFile()
				.equals(repo.getDirectory().getCanonicalFile())) {
			throw new WorktreeException(MessageFormat
					.format(JGitText.get().worktreeIsCurrent, path));
		}
		if (new File(wt.getGitDir(), Constants.MODULES).exists()) {
			throw new WorktreeException(MessageFormat
					.format(JGitText.get().worktreeHasSubmodules, path));
		}
	}
}
