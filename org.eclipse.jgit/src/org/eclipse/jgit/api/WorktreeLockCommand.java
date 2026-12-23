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

import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.Repository;

/**
 * Locks a linked worktree against pruning, moving and removal, like
 * {@code git worktree lock}.
 *
 * @see <a href="https://git-scm.com/docs/git-worktree">Git documentation about
 *      worktree</a>
 * @since 8.1
 */
public class WorktreeLockCommand extends GitCommand<Worktree> {
	private File path;

	private String reason;

	/**
	 * Create a command locking a worktree.
	 *
	 * @param repo
	 *            the repository
	 */
	protected WorktreeLockCommand(Repository repo) {
		super(repo);
	}

	/**
	 * Set the worktree to lock.
	 *
	 * @param path
	 *            the working directory of the worktree
	 * @return {@code this}
	 */
	public WorktreeLockCommand setPath(File path) {
		checkCallable();
		this.path = path;
		return this;
	}

	/**
	 * Set why the worktree is locked.
	 *
	 * @param reason
	 *            the reason, or {@code null}
	 * @return {@code this}
	 */
	public WorktreeLockCommand setReason(@Nullable String reason) {
		checkCallable();
		this.reason = reason;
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
			if (wt.isLocked()) {
				throw new WorktreeException(MessageFormat
						.format(JGitText.get().worktreeAlreadyLocked, path));
			}
			Files.writeString(locked.toPath(),
					(reason != null ? reason : "") + '\n', UTF_8); //$NON-NLS-1$
			return WorktreeListCommand.findLinked(repo, path);
		} catch (IOException e) {
			throw new JGitInternalException(e.getMessage(), e);
		}
	}
}
