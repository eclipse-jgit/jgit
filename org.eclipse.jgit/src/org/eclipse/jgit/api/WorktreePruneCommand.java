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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.internal.storage.file.Worktrees;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.util.FileUtils;

/**
 * Removes the administrative files of linked worktrees whose working directory
 * is gone, like {@code git worktree prune}. Locked worktrees are kept.
 *
 * @see <a href="https://git-scm.com/docs/git-worktree">Git documentation about
 *      worktree</a>
 * @since 8.1
 */
public class WorktreePruneCommand extends GitCommand<List<Worktree>> {
	private Instant expire;

	private boolean dryRun;

	/**
	 * Create a command pruning worktrees.
	 *
	 * @param repo
	 *            the repository
	 */
	protected WorktreePruneCommand(Repository repo) {
		super(repo);
	}

	/**
	 * Only prune worktrees whose index is older than the given time.
	 *
	 * @param expire
	 *            the time, or {@code null} to prune all missing worktrees
	 * @return {@code this}
	 */
	public WorktreePruneCommand setExpire(@Nullable Instant expire) {
		checkCallable();
		this.expire = expire;
		return this;
	}

	/**
	 * Only report what would be pruned.
	 *
	 * @param dryRun
	 *            whether to only report
	 * @return {@code this}
	 */
	public WorktreePruneCommand setDryRun(boolean dryRun) {
		checkCallable();
		this.dryRun = dryRun;
		return this;
	}

	/**
	 * {@inheritDoc}
	 *
	 * @return the pruned worktrees
	 */
	@Override
	public List<Worktree> call() throws GitAPIException {
		checkCallable();
		setCallable(false);
		try {
			List<Worktree> pruned = new ArrayList<>();
			for (Worktree wt : WorktreeListCommand.list(repo, expire)) {
				if (wt.isPrunable()) {
					pruned.add(wt);
					if (!dryRun) {
						FileUtils.delete(wt.getGitDir(), FileUtils.RECURSIVE);
					}
				}
			}
			if (!dryRun && !pruned.isEmpty()) {
				File worktrees = new File(repo.getCommonDirectory(),
						Worktrees.WORKTREES);
				FileUtils.delete(worktrees,
						FileUtils.SKIP_MISSING | FileUtils.IGNORE_ERRORS);
			}
			return pruned;
		} catch (IOException e) {
			throw new JGitInternalException(e.getMessage(), e);
		}
	}
}
