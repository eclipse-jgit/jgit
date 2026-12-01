/*
 * Copyright (C) 2026, Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.errors;

import java.io.IOException;
import java.text.MessageFormat;
import java.util.Objects;

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.internal.JGitText;

/**
 * Thrown when a checkout operation exceeds configured per-operation write
 * limits.
 *
 * @since 8.0
 */
public class CheckoutLimitExceededException extends IOException {
	private static final long serialVersionUID = 1L;

	/** Which configured checkout write limit was exceeded. */
	public enum Reason {
		/** Per-operation checkout byte write limit exceeded. */
		BYTES_EXCEEDED,
		/** Per-operation checkout file write count limit exceeded. */
		FILE_COUNT_EXCEEDED
	}

	private final Reason reason;
	private final long limit;

	/**
	 * Creates an exception indicating that a checkout write limit was exceeded.
	 *
	 * @param reason
	 *            which limit was exceeded
	 * @param limit
	 *            configured limit value that was exceeded
	 */
	public CheckoutLimitExceededException(@NonNull Reason reason, long limit) {
		super(formatMessage(Objects.requireNonNull(reason), limit));
		this.reason = reason;
		this.limit = limit;
	}

	/**
	 * Returns which configured checkout write limit was exceeded.
	 *
	 * @return the exceeded limit reason
	 */
	@NonNull
	public Reason getReason() {
		return reason;
	}

	/**
	 * Returns the configured limit value that was exceeded.
	 *
	 * @return the configured byte or file-count limit
	 */
	public long getLimit() {
		return limit;
	}

	private static String formatMessage(Reason reason, long limit) {
		return switch (reason) {
		case BYTES_EXCEEDED -> MessageFormat.format(
				JGitText.get().checkoutExceededMaxBytes, Long.valueOf(limit));
		case FILE_COUNT_EXCEEDED -> MessageFormat.format(
				JGitText.get().checkoutExceededMaxFiles, Long.valueOf(limit));
		};
	}
}
