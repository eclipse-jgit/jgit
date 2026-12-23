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
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.util.FileUtils;

/**
 * Unlocks a locked linked worktree, like {@code git worktree unlock}.
 *
 * @see <a href="https://git-scm.com/docs/git-worktree">Git documentation about
 *      worktree</a>
 * @since 8.1
 */
public class WorktreeUnlockCommand extends GitCommand<Worktree> {
	private File path;

	/**
	 * Create a command unlocking a worktree.
	 *
	 * @param repo
	 *            the repository
	 */
	protected WorktreeUnlockCommand(Repository repo) {
		super(repo);
	}

	/**
	 * Set the worktree to unlock.
	 *
	 * @param path
	 *            the working directory of the worktree
	 * @return {@code this}
	 */
	public WorktreeUnlockCommand setPath(File path) {
		checkCallable();
		this.path = path;
		return this;
	}

	@Override
	public Worktree call() throws GitAPIException {
		checkCallable();
		setCallable(false);
		if (path == null) {
			throw new WorktreeException(JGitText.get().worktreePathRequired);
		}
		try {
			Worktree wt = WorktreeListCommand.findLinked(repo, path);
			File locked = new File(wt.getGitDir(), "locked"); //$NON-NLS-1$
			if (!wt.isLocked()) {
				throw new WorktreeException(MessageFormat
						.format(JGitText.get().worktreeNotLocked, path));
			}
			FileUtils.delete(locked);
			return WorktreeListCommand.findLinked(repo, path);
		} catch (IOException e) {
			throw new JGitInternalException(e.getMessage(), e);
		}
	}
}
