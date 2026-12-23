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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.MessageFormat;

import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.util.FileUtils;

/**
 * Moves the working directory of a linked worktree, like
 * {@code git worktree move}.
 * <p>
 * Locked worktrees, worktrees with submodules and the worktree of the
 * repository the command runs on are refused.
 *
 * @see <a href="https://git-scm.com/docs/git-worktree">Git documentation about
 *      worktree</a>
 * @since 8.1
 */
public class WorktreeMoveCommand extends GitCommand<Worktree> {
	private File path;

	private File destination;

	/**
	 * Create a command moving a worktree.
	 *
	 * @param repo
	 *            the repository
	 */
	protected WorktreeMoveCommand(Repository repo) {
		super(repo);
	}

	/**
	 * Set the worktree to move.
	 *
	 * @param path
	 *            the working directory of the worktree
	 * @return {@code this}
	 */
	public WorktreeMoveCommand setPath(File path) {
		checkCallable();
		this.path = path;
		return this;
	}

	/**
	 * Set the new working directory, which must not exist.
	 *
	 * @param destination
	 *            the new working directory
	 * @return {@code this}
	 */
	public WorktreeMoveCommand setDestination(File destination) {
		checkCallable();
		this.destination = destination;
		return this;
	}

	/**
	 * {@inheritDoc}
	 *
	 * @return the moved worktree
	 */
	@Override
	public Worktree call() throws GitAPIException {
		checkCallable();
		setCallable(false);
		if (path == null || destination == null) {
			throw new WorktreeException(JGitText.get().worktreePathRequired);
		}
		try {
			Worktree wt = WorktreeListCommand.findLinked(repo, path);
			WorktreeRemoveCommand.checkCanMoveOrRemove(repo, wt, path);
			File workTree = wt.getWorkTree();
			if (workTree == null || !workTree.isDirectory()) {
				throw new WorktreeException(MessageFormat
						.format(JGitText.get().worktreeMissing, path));
			}
			File target = destination.getAbsoluteFile();
			if (target.exists()) {
				throw new WorktreeException(MessageFormat.format(
						JGitText.get().worktreeDestinationExists, target));
			}
			FileUtils.mkdirs(target.getParentFile(), true);
			FileUtils.rename(workTree, target);
			File dotGit = new File(target, Constants.DOT_GIT);
			// rewrite both links, a relative .git file would point nowhere
			Files.writeString(dotGit.toPath(),
					"gitdir: " + wt.getGitDir().getAbsolutePath() + '\n', //$NON-NLS-1$
					UTF_8);
			Files.writeString(
					new File(wt.getGitDir(), Constants.GITDIR_FILE).toPath(),
					dotGit.getCanonicalPath() + '\n', UTF_8);
			return WorktreeListCommand.findLinked(repo, target);
		} catch (IOException e) {
			throw new JGitInternalException(e.getMessage(), e);
		}
	}
}
