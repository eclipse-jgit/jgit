/*
 * Copyright (C) 2026 Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.transport.sshd;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.session.Session;
import org.apache.sshd.common.session.SessionListener;
import org.junit.Test;

/**
 * Unit tests for {@link SshdSessionListenerAdapter}.
 */
public class SshdSessionListenerAdapterTest {

	private static final String USERNAME = "alice";

	private static final String CLIENT_VERSION = "SSH-2.0-Client";

	private static final String SERVER_VERSION = "SSH-2.0-Server";

	private static final List<String> EXTRA_LINES = List.of("banner-line");

	private static final String CLIENT_KEX = "mlkem768x25519-sha256,curve25519-sha256";

	private static final String SERVER_KEX = "curve25519-sha256,ecdh-sha2-nistp256";

	private static final String NEGOTIATED_KEX = "mlkem768x25519-sha256";

	private static final String DISCONNECT_MESSAGE = "bye";

	private static final String DISCONNECT_LANGUAGE = "en";

	@Test
	public void testForwardsSessionEstablished() {
		Fixture fixture = createFixture();
		when(fixture.apacheSession.getUsername()).thenReturn(USERNAME);

		fixture.apacheListener.sessionEstablished(fixture.apacheSession);

		verify(fixture.jgitListener).sessionEstablished(
				argThat(ctx -> USERNAME.equals(ctx.getUsername())));
	}

	@Test
	public void testForwardsSessionCreated() {
		Fixture fixture = createFixture();
		when(fixture.apacheSession.getUsername()).thenReturn(USERNAME);

		fixture.apacheListener.sessionCreated(fixture.apacheSession);

		verify(fixture.jgitListener).sessionCreated(
				argThat(ctx -> USERNAME.equals(ctx.getUsername())));
	}

	@Test
	public void testForwardsSessionClosed() {
		Fixture fixture = createFixture();
		when(fixture.apacheSession.getUsername()).thenReturn(USERNAME);

		fixture.apacheListener.sessionClosed(fixture.apacheSession);

		verify(fixture.jgitListener).sessionClosed(
				argThat(ctx -> USERNAME.equals(ctx.getUsername())));
	}

	@Test
	public void testForwardsSessionPeerIdentificationSend() {
		Fixture fixture = createFixture();

		fixture.apacheListener.sessionPeerIdentificationSend(
				fixture.apacheSession, CLIENT_VERSION, EXTRA_LINES);

		verify(fixture.jgitListener).sessionPeerIdentificationSend(any(),
				eq(CLIENT_VERSION), eq(EXTRA_LINES));
	}

	@Test
	public void testForwardsSessionPeerIdentificationLine() {
		Fixture fixture = createFixture();

		fixture.apacheListener.sessionPeerIdentificationLine(
				fixture.apacheSession, SERVER_VERSION, EXTRA_LINES);

		verify(fixture.jgitListener).sessionPeerIdentificationLine(any(),
				eq(SERVER_VERSION), eq(EXTRA_LINES));
	}

	@Test
	public void testForwardsSessionPeerIdentificationReceived() {
		Fixture fixture = createFixture();

		fixture.apacheListener.sessionPeerIdentificationReceived(
				fixture.apacheSession, SERVER_VERSION, EXTRA_LINES);

		verify(fixture.jgitListener).sessionPeerIdentificationReceived(any(),
				eq(SERVER_VERSION), eq(EXTRA_LINES));
	}

	@Test
	public void testForwardsSessionNegotiationOptionsCreated() {
		Fixture fixture = createFixture();
		Map<org.apache.sshd.common.kex.KexProposalOption, String> clientApache = Map
				.of(org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						CLIENT_KEX);

		fixture.apacheListener.sessionNegotiationOptionsCreated(
				fixture.apacheSession, clientApache);

		verify(fixture.jgitListener).sessionNegotiationOptionsCreated(any(),
				eq(Map.of(KexProposalOption.ALGORITHMS, CLIENT_KEX)));
	}

	@Test
	public void testForwardsSessionNegotiationStart() {
		Fixture fixture = createFixture();
		Map<org.apache.sshd.common.kex.KexProposalOption, String> clientApache = Map
				.of(org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						CLIENT_KEX);
		Map<org.apache.sshd.common.kex.KexProposalOption, String> serverApache = Map
				.of(org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						SERVER_KEX);

		fixture.apacheListener.sessionNegotiationStart(fixture.apacheSession,
				clientApache, serverApache);

		verify(fixture.jgitListener).sessionNegotiationStart(any(),
				eq(Map.of(KexProposalOption.ALGORITHMS, CLIENT_KEX)),
				eq(Map.of(KexProposalOption.ALGORITHMS, SERVER_KEX)));
	}

	@Test
	public void testForwardsSessionNegotiationEnd() {
		Fixture fixture = createFixture();
		Map<org.apache.sshd.common.kex.KexProposalOption, String> clientApache = Map
				.of(org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						CLIENT_KEX);
		Map<org.apache.sshd.common.kex.KexProposalOption, String> serverApache = Map
				.of(org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						SERVER_KEX);
		Map<org.apache.sshd.common.kex.KexProposalOption, String> negotiatedApache = Map
				.of(org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						NEGOTIATED_KEX);
		Throwable failure = new IllegalStateException("kex failed");

		fixture.apacheListener.sessionNegotiationEnd(fixture.apacheSession,
				clientApache, serverApache, negotiatedApache, failure);

		verify(fixture.jgitListener).sessionNegotiationEnd(any(),
				eq(Map.of(KexProposalOption.ALGORITHMS, CLIENT_KEX)),
				eq(Map.of(KexProposalOption.ALGORITHMS, SERVER_KEX)),
				eq(Map.of(KexProposalOption.ALGORITHMS, NEGOTIATED_KEX)),
				same(failure));
	}

	@Test
	public void testForwardsSessionEvent() {
		Fixture fixture = createFixture();

		fixture.apacheListener.sessionEvent(fixture.apacheSession,
				SessionListener.Event.KeyEstablished);

		verify(fixture.jgitListener).sessionEvent(any(),
				eq(SshdSessionListener.Event.KEY_ESTABLISHED));
	}

	@Test
	public void testForwardsSessionException() {
		Fixture fixture = createFixture();
		Throwable error = new RuntimeException("io error");

		fixture.apacheListener.sessionException(fixture.apacheSession, error);

		verify(fixture.jgitListener).sessionException(any(), same(error));
	}

	@Test
	public void testForwardsSessionDisconnect() {
		Fixture fixture = createFixture();

		fixture.apacheListener.sessionDisconnect(fixture.apacheSession, 11,
				DISCONNECT_MESSAGE, DISCONNECT_LANGUAGE, true);

		verify(fixture.jgitListener).sessionDisconnect(any(), eq(11),
				eq(DISCONNECT_MESSAGE), eq(DISCONNECT_LANGUAGE), eq(true));
	}

	@Test
	public void testNullSessionEventIsIgnored() {
		Fixture fixture = createFixture();

		fixture.apacheListener.sessionEvent(fixture.apacheSession, null);

		verifyNoInteractions(fixture.jgitListener);
	}

	@Test
	public void testNonClientSessionIsIgnored() {
		Fixture fixture = createFixture();

		fixture.apacheListener.sessionCreated(mock(Session.class));

		verifyNoInteractions(fixture.jgitListener);
	}

	@Test
	public void testNullSessionIsIgnored() {
		Fixture fixture = createFixture();

		fixture.apacheListener.sessionCreated(null);

		verifyNoInteractions(fixture.jgitListener);
	}

	private static Fixture createFixture() {
		SshdSessionListener jgitListener = mock(SshdSessionListener.class);
		return new Fixture(jgitListener,
				new SshdSessionListenerAdapter(jgitListener),
				mock(ClientSession.class));
	}

	private static final class Fixture {
		final SshdSessionListener jgitListener;

		final SessionListener apacheListener;

		final ClientSession apacheSession;

		Fixture(SshdSessionListener jgitListener,
				SessionListener apacheListener, ClientSession apacheSession) {
			this.jgitListener = jgitListener;
			this.apacheListener = apacheListener;
			this.apacheSession = apacheSession;
		}
	}
}
