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
import static org.junit.Assert.assertNull;

import java.util.EnumSet;
import java.util.Map;

import org.apache.sshd.common.session.SessionListener;
import org.eclipse.jgit.transport.sshd.SshdSessionListener;
import org.junit.Test;

/**
 * Unit tests for {@link SshdSessionListenerEventConverter}.
 */
public class SshdSessionListenerEventConverterTest {

	@Test
	public void testFromApacheMapsAllEvents() {
		Map<SessionListener.Event, SshdSessionListener.Event> expected = Map.of(
				SessionListener.Event.KeyEstablished,
				SshdSessionListener.Event.KEY_ESTABLISHED,
				SessionListener.Event.Authenticated,
				SshdSessionListener.Event.AUTHENTICATED,
				SessionListener.Event.KexCompleted,
				SshdSessionListener.Event.KEX_COMPLETED);

		assertEquals(EnumSet.allOf(SessionListener.Event.class),
				expected.keySet());
		assertEquals(EnumSet.allOf(SshdSessionListener.Event.class),
				EnumSet.copyOf(expected.values()));
		expected.forEach((apache, jgit) -> assertEquals(jgit,
				SshdSessionListenerEventConverter.fromApache(apache)));
	}

	@Test
	public void testFromApacheReturnsNullForNull() {
		assertNull(SshdSessionListenerEventConverter.fromApache(null));
	}
}
