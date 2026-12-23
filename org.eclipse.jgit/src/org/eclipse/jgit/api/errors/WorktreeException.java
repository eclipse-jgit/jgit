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

/**
 * Thrown when a worktree command cannot be carried out, for example because the
 * target directory is not empty or the worktree is locked.
 *
 * @since 8.1
 */
public class WorktreeException extends GitAPIException {
	private static final long serialVersionUID = 1L;

	/**
	 * Create an exception with a message.
	 *
	 * @param message
	 *            error message
	 */
	public WorktreeException(String message) {
		super(message);
	}

	/**
	 * Create an exception with a message and a cause.
	 *
	 * @param message
	 *            error message
	 * @param cause
	 *            the cause
	 */
	public WorktreeException(String message, Throwable cause) {
		super(message, cause);
	}
}
