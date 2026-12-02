/*
 * Copyright (C) 2026, Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.util;

import java.io.IOException;
import java.io.OutputStream;
import java.text.MessageFormat;
import java.util.Objects;

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.dircache.CheckoutLimits;
import org.eclipse.jgit.internal.JGitText;

/** Tracks cumulative byte and file-count write budgets for a single checkout. */
public class CheckoutLimiter {
	/**
	 * Thrown when a checkout operation exceeds configured per-operation write
	 * limits.
	 */
	public static class CheckoutLimitExceededException extends IOException {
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

		private CheckoutLimitExceededException(@NonNull Reason reason,
				long limit) {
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
			case BYTES_EXCEEDED ->
				MessageFormat.format(JGitText.get().checkoutExceededMaxBytes,
						Long.valueOf(limit));
			case FILE_COUNT_EXCEEDED ->
				MessageFormat.format(JGitText.get().checkoutExceededMaxFiles,
						Long.valueOf(limit));
			};
		}
	}

	private static final CheckoutLimiter NOOP = new NoopCheckoutLimiter();

	private final long maxBytes;
	private final int maxFiles;
	private long usedBytes;
	private int fileCount;

	CheckoutLimiter(CheckoutLimits limits) {
		this.maxBytes = limits.maxBytes();
		this.maxFiles = limits.maxFiles();
	}

	/**
	 * Creates a fresh limiter for the given checkout limits, or returns a no-op
	 * limiter when all limits are disabled.
	 *
	 * @param limits
	 *            configured checkout limits
	 * @return a non-null {@link CheckoutLimiter}
	 */
	@NonNull
	public static CheckoutLimiter create(@NonNull CheckoutLimits limits) {
		Objects.requireNonNull(limits);
		return limits.isUnlimited() ? NOOP : new CheckoutLimiter(limits);
	}

	/**
	 * Returns whether a positive byte limit is configured.
	 *
	 * @return {@code true} if a positive byte limit is configured
	 */
	public boolean hasByteLimit() {
		return maxBytes > 0L;
	}

	/**
	 * Records one file written during the checkout operation.
	 *
	 * @throws CheckoutLimitExceededException
	 *             if the configured file-count limit would be exceeded
	 */
	public void recordFile() throws CheckoutLimitExceededException {
		if (maxFiles > 0) {
			if (fileCount >= maxFiles) {
				throw new CheckoutLimitExceededException(
						CheckoutLimitExceededException.Reason.FILE_COUNT_EXCEEDED,
						maxFiles);
			}
			fileCount++;
		}
	}

	/**
	 * Verifies {@code bytes} fits in the remaining byte budget without
	 * debiting.
	 *
	 * @param bytes
	 *            non-negative number of bytes to check
	 * @throws CheckoutLimitExceededException
	 *             if {@code bytes} exceeds the remaining byte budget
	 * @throws IllegalArgumentException
	 *             if {@code bytes} is negative
	 */
	public void checkBytes(long bytes) throws CheckoutLimitExceededException {
		checkNonNegative(bytes);
		if (maxBytes > 0L && bytes > maxBytes - usedBytes) {
			throw new CheckoutLimitExceededException(
					CheckoutLimitExceededException.Reason.BYTES_EXCEEDED,
					maxBytes);
		}
	}

	/**
	 * Charges {@code bytes} against the cumulative byte budget.
	 *
	 * @param bytes
	 *            non-negative number of bytes to charge
	 * @throws CheckoutLimitExceededException
	 *             if {@code bytes} exceeds the remaining byte budget
	 * @throws IllegalArgumentException
	 *             if {@code bytes} is negative
	 */
	public void recordBytes(long bytes) throws CheckoutLimitExceededException {
		checkBytes(bytes);
		if (maxBytes > 0L) {
			usedBytes += bytes;
		}
	}

	/**
	 * Wraps {@code delegate} so every written byte permanently debits budget.
	 *
	 * @param delegate
	 *            output stream to wrap
	 * @return an {@link OutputStream} enforcing the byte budget, or
	 *         {@code delegate} when no byte limit is configured
	 */
	@NonNull
	public OutputStream wrapOutputStream(@NonNull OutputStream delegate) {
		Objects.requireNonNull(delegate);
		return maxBytes <= 0L ? delegate : new LimitingOutputStream(delegate);
	}

	private static void checkNonNegative(long bytes) {
		if (bytes < 0L) {
			throw new IllegalArgumentException(MessageFormat.format(
					JGitText.get().checkoutNegativeByteCount,
					Long.valueOf(bytes)));
		}
	}

	private static final class NoopCheckoutLimiter extends CheckoutLimiter {
		NoopCheckoutLimiter() {
			super(CheckoutLimits.UNLIMITED);
		}

		@Override
		public boolean hasByteLimit() {
			return false;
		}

		@Override
		public void recordFile() {
			// No-op.
		}

		@Override
		public void checkBytes(long bytes) {
			checkNonNegative(bytes);
		}

		@Override
		public void recordBytes(long bytes) {
			checkNonNegative(bytes);
		}

		@Override
		@NonNull
		public OutputStream wrapOutputStream(@NonNull OutputStream delegate) {
			return Objects.requireNonNull(delegate);
		}
	}

	private final class LimitingOutputStream extends OutputStream {
		private final OutputStream delegate;

		LimitingOutputStream(OutputStream delegate) {
			this.delegate = delegate;
		}

		@Override
		public void write(int b) throws IOException {
			recordBytes(1L);
			delegate.write(b);
		}

		@Override
		public void write(byte[] b, int off, int len) throws IOException {
			Objects.checkFromIndexSize(off, len, b.length);
			if (len > 0) {
				recordBytes(len);
				delegate.write(b, off, len);
			}
		}

		@Override
		public void flush() throws IOException {
			delegate.flush();
		}

		@Override
		public void close() throws IOException {
			delegate.close();
		}
	}
}
