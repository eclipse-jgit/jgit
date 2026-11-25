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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Map;

import org.apache.sshd.client.session.ClientSession;
import org.eclipse.jgit.transport.sshd.KexProposalOption;
import org.eclipse.jgit.transport.sshd.SshdSessionContext;
import org.junit.Test;

/**
 * Unit tests for {@link SshdSessionContextConverter}.
 */
public class SshdSessionContextConverterTest {

	private static final String USERNAME = "alice";

	private static final String CLIENT_VERSION = "SSH-2.0-JGit";

	private static final String SERVER_VERSION = "SSH-2.0-Server";

	private static final String KEX_ALGORITHM = "mlkem768x25519-sha256";

	@Test
	public void testFromApacheReturnsNullForNull() {
		assertNull(SshdSessionContextConverter.fromApache(null));
	}

	@Test
	public void testFromApacheCopiesAllClientSessionFields() {
		SocketAddress connectAddress = InetSocketAddress
				.createUnresolved("git.example", 22);
		SocketAddress localAddress = new InetSocketAddress("127.0.0.1", 50000);
		SocketAddress remoteAddress = new InetSocketAddress("127.0.0.1", 2222);
		byte[] sessionId = new byte[] { 1, 2, 3 };
		ClientSession session = mock(ClientSession.class);
		when(session.getConnectAddress()).thenReturn(connectAddress);
		when(session.getLocalAddress()).thenReturn(localAddress);
		when(session.getRemoteAddress()).thenReturn(remoteAddress);
		when(session.getUsername()).thenReturn(USERNAME);
		when(session.getClientVersion()).thenReturn(CLIENT_VERSION);
		when(session.getServerVersion()).thenReturn(SERVER_VERSION);
		when(session.getSessionId()).thenReturn(sessionId);
		when(session.getKexNegotiationResult()).thenReturn(
				Map.of(org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						KEX_ALGORITHM));
		when(Boolean.valueOf(session.isAuthenticated()))
				.thenReturn(Boolean.TRUE);
		when(Boolean.valueOf(session.isOpen())).thenReturn(Boolean.FALSE);

		SshdSessionContext context = SshdSessionContextConverter
				.fromApache(session);

		assertEquals(connectAddress, context.getConnectAddress());
		assertEquals(localAddress, context.getLocalAddress());
		assertEquals(remoteAddress, context.getRemoteAddress());
		assertEquals(USERNAME, context.getUsername());
		assertEquals(CLIENT_VERSION, context.getClientVersion());
		assertEquals(SERVER_VERSION, context.getServerVersion());
		assertArrayEquals(sessionId, context.getSessionId());
		assertEquals(Map.of(KexProposalOption.ALGORITHMS, KEX_ALGORITHM),
				context.getKexNegotiationResult());
		assertTrue(context.isAuthenticated());
		assertFalse(context.isOpen());
	}
}
