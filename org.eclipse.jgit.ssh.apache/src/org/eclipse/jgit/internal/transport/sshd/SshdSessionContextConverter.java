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

import org.apache.sshd.client.session.ClientSession;
import org.eclipse.jgit.transport.sshd.SshdSessionContext;

/**
 * Converts an Apache MINA sshd {@link ClientSession} into an immutable
 * {@link SshdSessionContext} snapshot without exposing Apache MINA sshd types.
 */
final class SshdSessionContextConverter {

	private SshdSessionContextConverter() {
		// No instantiation
	}

	static SshdSessionContext fromApache(ClientSession session) {
		if (session == null) {
			return null;
		}
		return SshdSessionContext.builder()
				.connectAddress(session.getConnectAddress())
				.localAddress(session.getLocalAddress())
				.remoteAddress(session.getRemoteAddress())
				.username(session.getUsername())
				.clientVersion(session.getClientVersion())
				.serverVersion(session.getServerVersion())
				.sessionId(session.getSessionId())
				.kexNegotiationResult(KexProposalOptionConverter
						.fromApacheMap(session.getKexNegotiationResult()))
				.authenticated(session.isAuthenticated()).open(session.isOpen())
				.build();
	}
}
