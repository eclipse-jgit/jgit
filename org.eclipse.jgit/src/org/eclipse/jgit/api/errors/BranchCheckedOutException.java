/*
 * Copyright (C) 2026, vogella GmbH and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.api.errors;

import java.io.File;

import org.eclipse.jgit.annotations.Nullable;

/**
 * Thrown when a branch cannot be checked out because another worktree of the
 * repository has it checked out.
 *
 * @since 8.1
 */
public class BranchCheckedOutException extends GitAPIException {
	private static final long serialVersionUID = 1L;

	private final String branch;

	private final File workTree;

	/**
	 * Create an exception.
	 *
	 * @param message
	 *            error message
	 * @param branch
	 *            full name of the branch
	 * @param workTree
	 *            working directory of the worktree that has the branch checked
	 *            out, or {@code null} if unknown
	 */
	public BranchCheckedOutException(String message, String branch,
			@Nullable File workTree) {
		super(message);
		this.branch = branch;
		this.workTree = workTree;
	}

	/**
	 * Get the branch.
	 *
	 * @return full name of the branch that is checked out elsewhere
	 */
	public String getBranch() {
		return branch;
	}

	/**
	 * Get the worktree that has the branch checked out.
	 *
	 * @return its working directory, or {@code null} if unknown
	 */
	@Nullable
	public File getWorkTree() {
		return workTree;
	}
}
