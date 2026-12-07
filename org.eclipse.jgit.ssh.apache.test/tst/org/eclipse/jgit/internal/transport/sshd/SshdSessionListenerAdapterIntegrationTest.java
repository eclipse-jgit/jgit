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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.config.hosts.HostConfigEntryResolver;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.keyprovider.KeyIdentityProvider;
import org.apache.sshd.server.SshServer;
import org.eclipse.jgit.transport.sshd.SshdSessionContext;
import org.eclipse.jgit.transport.sshd.SshdSessionListener;
import org.eclipse.jgit.transport.sshd.SshdSessionListener.Event;
import org.junit.Test;

/**
 * Narrow integration test exercising {@link SshdSessionListenerAdapter} against
 * a live Apache MINA SSHD client and server.
 */
public class SshdSessionListenerAdapterIntegrationTest {

	private static final String TEST_USER = "testuser";

	private static final String TEST_PASS = "testpass";

	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	@Test
	public void testConnectAndDisconnect() throws Exception {
		Map<Event, SshdSessionContext> events = new ConcurrentHashMap<>();
		AtomicBoolean closed = new AtomicBoolean();
		SshdSessionListener listener = new SshdSessionListener() {
			@Override
			public void sessionEvent(SshdSessionContext context, Event event) {
				events.put(event, context);
			}

			@Override
			public void sessionClosed(SshdSessionContext context) {
				closed.set(true);
			}
		};

		SshServer server = createServer();
		SshClient client = createClient(listener);
		try {
			server.start();
			client.start();
			connectAndAuthenticate(client, server.getPort());
		} finally {
			stopQuietly(client, server);
		}

		assertTrue(closed.get());
		assertTrue(events.containsKey(Event.KEX_COMPLETED));
		assertTrue(events.containsKey(Event.KEY_ESTABLISHED));
		assertTrue(events.containsKey(Event.AUTHENTICATED));

		SshdSessionContext ctx = events.get(Event.AUTHENTICATED);
		assertEquals(TEST_USER, ctx.getUsername());
		assertTrue(ctx.isAuthenticated());
		assertNotNull(ctx.getSessionId());
		assertFalse(ctx.getKexNegotiationResult().isEmpty());
	}

	private static SshServer createServer() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair hostKey = generator.generateKeyPair();

		SshServer server = SshServer.setUpDefaultServer();
		server.setHost("localhost");
		server.setPort(0);
		server.setKeyPairProvider(_ -> Collections.singletonList(hostKey));
		server.setPasswordAuthenticator(
				(u, p, _) -> TEST_USER.equals(u) && TEST_PASS.equals(p));
		return server;
	}

	private static SshClient createClient(SshdSessionListener listener) {
		SshClient client = SshClient.setUpDefaultClient();
		client.setKeyIdentityProvider(KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
		client.setHostConfigEntryResolver(HostConfigEntryResolver.EMPTY);
		client.addSessionListener(new SshdSessionListenerAdapter(listener));
		return client;
	}

	private static void connectAndAuthenticate(SshClient client, int port)
			throws IOException {
		try (ClientSession session = client
				.connect(TEST_USER, "localhost", port).verify(TIMEOUT)
				.getSession()) {
			session.addPasswordIdentity(TEST_PASS);
			session.auth().verify(TIMEOUT);
		}
	}

	private static void stopQuietly(SshClient client, SshServer server)
			throws IOException {
		try {
			client.stop();
		} finally {
			server.stop(true);
		}
	}
}
