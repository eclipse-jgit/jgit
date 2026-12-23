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

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;

/**
 * A worktree of a repository: the main worktree or a linked worktree created
 * with {@code git worktree add}.
 * <p>
 * Instances are snapshots returned by {@link WorktreeListCommand}.
 *
 * @since 8.1
 */
public final class Worktree {
	private final String name;

	private final File gitDir;

	private final File workTree;

	private final boolean bare;

	private final String branch;

	private final ObjectId head;

	private final String lockReason;

	private final String prunableReason;

	Worktree(@Nullable String name, File gitDir, @Nullable File workTree,
			boolean bare, @Nullable String branch, @Nullable ObjectId head,
			@Nullable String lockReason, @Nullable String prunableReason) {
		this.name = name;
		this.gitDir = gitDir;
		this.workTree = workTree;
		this.bare = bare;
		this.branch = branch;
		this.head = head;
		this.lockReason = lockReason;
		this.prunableReason = prunableReason;
	}

	/**
	 * Whether this is the main worktree, whose git directory is the common
	 * directory of the repository.
	 *
	 * @return {@code true} for the main worktree
	 */
	public boolean isMain() {
		return name == null;
	}

	/**
	 * Get the name of a linked worktree, which is the name of its directory
	 * below {@code $GIT_COMMON_DIR/worktrees}.
	 *
	 * @return the name, or {@code null} for the main worktree
	 */
	@Nullable
	public String getName() {
		return name;
	}

	/**
	 * Get the git directory of this worktree.
	 *
	 * @return the git directory
	 */
	@NonNull
	public File getGitDir() {
		return gitDir;
	}

	/**
	 * Get the working directory of this worktree.
	 *
	 * @return the working directory, or {@code null} for a bare main repository
	 *         or a linked worktree whose {@code gitdir} file is missing
	 */
	@Nullable
	public File getWorkTree() {
		return workTree;
	}

	/**
	 * Whether this is the main worktree of a bare repository.
	 *
	 * @return {@code true} if bare
	 */
	public boolean isBare() {
		return bare;
	}

	/**
	 * Get the branch checked out in this worktree.
	 *
	 * @return the full name of the branch HEAD points to, such as
	 *         {@code refs/heads/main}, or {@code null} if HEAD is detached
	 */
	@Nullable
	public String getBranch() {
		return branch;
	}

	/**
	 * Whether HEAD of this worktree is detached.
	 *
	 * @return {@code true} if HEAD is detached
	 */
	public boolean isDetached() {
		return branch == null;
	}

	/**
	 * Get the commit HEAD of this worktree points to.
	 *
	 * @return the commit, or {@code null} if the branch is unborn
	 */
	@Nullable
	public ObjectId getHead() {
		return head;
	}

	/**
	 * Whether this worktree is locked against pruning, moving and removal.
	 *
	 * @return {@code true} if locked
	 */
	public boolean isLocked() {
		return lockReason != null;
	}

	/**
	 * Get the reason given when this worktree was locked.
	 *
	 * @return the reason, empty if none was given, or {@code null} if the
	 *         worktree is not locked
	 */
	@Nullable
	public String getLockReason() {
		return lockReason;
	}

	/**
	 * Whether {@code git worktree prune} would remove the administrative files
	 * of this worktree.
	 *
	 * @return {@code true} if prunable
	 */
	public boolean isPrunable() {
		return prunableReason != null;
	}

	/**
	 * Get why this worktree is prunable.
	 *
	 * @return the reason, or {@code null} if it is not prunable
	 */
	@Nullable
	public String getPrunableReason() {
		return prunableReason;
	}

	/**
	 * Open a repository working on this worktree.
	 *
	 * @return a new repository, which the caller has to close
	 * @throws IOException
	 *             if the repository cannot be opened
	 */
	@NonNull
	public Repository openRepository() throws IOException {
		FileRepositoryBuilder builder = new FileRepositoryBuilder()
				.setGitDir(gitDir);
		if (workTree != null) {
			builder.setWorkTree(workTree);
		}
		return builder.build();
	}

	@SuppressWarnings("nls")
	@Override
	public String toString() {
		return "Worktree[" + (isMain() ? "main" : name) + ", "
				+ (bare ? "bare" : workTree) + ", "
				+ (branch != null ? branch : "detached") + ", "
				+ (head != null ? head.name() : "unborn") + "]";
	}
}
