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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jgit.junit.ssh.SshTestHarness;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.transport.SshSessionFactory;
import org.eclipse.jgit.transport.sshd.SshdSessionListener.Event;
import org.eclipse.jgit.util.FS;
import org.junit.Test;

/**
 * End-to-end integration test for {@link SshdSessionListener} wired through
 * {@link SshdSessionFactoryBuilder}.
 */
public class SshdSessionListenerTest extends SshTestHarness {

	private final Map<Event, SshdSessionContext> events = new ConcurrentHashMap<>();

	private final AtomicBoolean closed = new AtomicBoolean();

	@Override
	protected SshSessionFactory createSessionFactory() {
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
		return new SshdSessionFactoryBuilder() //
				.setHomeDirectory(FS.DETECTED.userHome()) //
				.setSshDirectory(sshDir) //
				.addSessionListener(listener) //
				.build(new JGitKeyCache());
	}

	@Override
	protected void installConfig(String... config) {
		File configFile = new File(sshDir, Constants.CONFIG);
		try {
			Files.write(configFile.toPath(), Arrays.asList(config));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@Test
	public void testBuilderListenerObservesSession() throws Exception {
		String uri = "ssh://" + TEST_USER + "@localhost:" + testPort
				+ "/doesntmatter";
		cloneWith(uri, new File(getTemporaryDirectory(), "cloned"),
				/* credentialsProvider= */ null, "Host localhost",
				"IdentityFile " + privateKey1.getAbsolutePath());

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
}
