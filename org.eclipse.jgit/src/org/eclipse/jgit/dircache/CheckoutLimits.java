/*
 * Copyright (C) 2026, Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.dircache;

import java.text.MessageFormat;

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.internal.JGitText;

/**
 * Immutable per-operation write limits for checkout operations.
 * <p>
 * Limits bound bytes and files written to the working tree by a single
 * {@link Checkout} instance. External smudge filters executed via
 * {@link org.eclipse.jgit.util.FS#runInShell} are not independently bounded
 * before writing to the checkout output stream. A limit value of {@code 0}
 * disables enforcement for that dimension.
 *
 * @param maxBytes
 *            maximum bytes written during a single checkout operation
 *            ({@code 0} for unlimited)
 * @param maxFiles
 *            maximum files written during a single checkout operation
 *            ({@code 0} for unlimited)
 * @since 8.0
 */
public record CheckoutLimits(long maxBytes, int maxFiles) {
	/** No write limits on checkout operations. */
	public static final CheckoutLimits UNLIMITED = new CheckoutLimits(0L, 0);

	/**
	 * Validates that configured limits are non-negative.
	 *
	 * @param maxBytes
	 *            maximum bytes written ({@code 0} for unlimited)
	 * @param maxFiles
	 *            maximum files written ({@code 0} for unlimited)
	 * @throws IllegalArgumentException
	 *             if {@code maxBytes} or {@code maxFiles} is negative
	 */
	public CheckoutLimits {
		if (maxBytes < 0L) {
			throw new IllegalArgumentException(MessageFormat.format(
					JGitText.get().checkoutLimitMustBeNonNegative,
					"maxBytes", Long.valueOf(maxBytes))); //$NON-NLS-1$
		}
		if (maxFiles < 0) {
			throw new IllegalArgumentException(MessageFormat.format(
					JGitText.get().checkoutLimitMustBeNonNegative,
					"maxFiles", Integer.valueOf(maxFiles))); //$NON-NLS-1$
		}
	}

	/**
	 * Returns a copy with the maximum bytes written during a single checkout
	 * operation.
	 *
	 * @param newMaxBytes
	 *            maximum bytes written ({@code 0} for unlimited)
	 * @return a new {@link CheckoutLimits} with the updated byte limit
	 * @throws IllegalArgumentException
	 *             if {@code newMaxBytes} is negative
	 */
	@NonNull
	public CheckoutLimits withMaxBytes(long newMaxBytes) {
		return new CheckoutLimits(newMaxBytes, maxFiles);
	}

	/**
	 * Returns a copy with the maximum files written during a single checkout
	 * operation.
	 *
	 * @param newMaxFiles
	 *            maximum files written ({@code 0} for unlimited)
	 * @return a new {@link CheckoutLimits} with the updated file-count limit
	 * @throws IllegalArgumentException
	 *             if {@code newMaxFiles} is negative
	 */
	@NonNull
	public CheckoutLimits withMaxFiles(int newMaxFiles) {
		return new CheckoutLimits(maxBytes, newMaxFiles);
	}

	/**
	 * Returns whether all limits are disabled.
	 *
	 * @return {@code true} if both byte and file-count limits are {@code 0}
	 */
	public boolean isUnlimited() {
		return maxBytes == 0L && maxFiles == 0;
	}
}
