/*
 * Copyright (C) 2026 Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.transport.sshd;

import org.apache.sshd.common.session.SessionListener;
import org.eclipse.jgit.transport.sshd.SshdSessionListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts Apache MINA sshd
 * {@link org.apache.sshd.common.session.SessionListener.Event} values into
 * JGit's {@link org.eclipse.jgit.transport.sshd.SshdSessionListener.Event}
 * without exposing Apache MINA sshd types.
 */
final class SshdSessionListenerEventConverter {

	private static final Logger LOG = LoggerFactory
			.getLogger(SshdSessionListenerEventConverter.class);

	private SshdSessionListenerEventConverter() {
		// No instantiation
	}

	static SshdSessionListener.Event fromApache(SessionListener.Event event) {
		return switch (event) {
		case KeyEstablished -> SshdSessionListener.Event.KEY_ESTABLISHED;
		case Authenticated -> SshdSessionListener.Event.AUTHENTICATED;
		case KexCompleted -> SshdSessionListener.Event.KEX_COMPLETED;
		case null -> null;
		default -> {
			LOG.warn("Unrecognized Apache SSHD session event: {}", event); //$NON-NLS-1$
			yield null;
		}
		};
	}
}
