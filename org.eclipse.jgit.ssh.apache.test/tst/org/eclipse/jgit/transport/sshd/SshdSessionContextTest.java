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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import java.util.EnumMap;
import java.util.Map;

import org.junit.Test;

/**
 * Unit tests for {@link SshdSessionContext}.
 */
public class SshdSessionContextTest {

	private static final String KEX_ALGORITHM = "curve25519-sha256";

	@Test
	public void testSessionIdDefensiveCopy() {
		byte[] original = new byte[] { 10, 20, 30 };
		SshdSessionContext ctx = SshdSessionContext.builder()
				.sessionId(original)
				.build();

		original[0] = 99;
		byte[] firstRead = ctx.getSessionId();
		assertArrayEquals(new byte[] { 10, 20, 30 }, firstRead);

		firstRead[1] = 88;
		assertArrayEquals(new byte[] { 10, 20, 30 }, ctx.getSessionId());
	}

	@Test
	public void testMutatingInputKexMapDoesNotAffectBuiltContext() {
		Map<KexProposalOption, String> inputKex = new EnumMap<>(
				KexProposalOption.class);
		inputKex.put(KexProposalOption.ALGORITHMS, KEX_ALGORITHM);

		SshdSessionContext context = SshdSessionContext.builder()
				.kexNegotiationResult(inputKex)
				.build();
		inputKex.put(KexProposalOption.ALGORITHMS, "mutated");

		assertEquals(
				Map.of(KexProposalOption.ALGORITHMS, KEX_ALGORITHM),
				context.getKexNegotiationResult());
	}

	@Test
	public void testReusingBuilderDoesNotAffectPreviouslyBuiltContext() {
		Map<KexProposalOption, String> expected = Map
				.of(KexProposalOption.ALGORITHMS, KEX_ALGORITHM);
		SshdSessionContext.Builder builder = SshdSessionContext.builder()
				.kexNegotiationResult(expected);
		SshdSessionContext context = builder.build();

		builder.kexNegotiationResult(null);

		assertEquals(expected, context.getKexNegotiationResult());
	}

	@Test
	public void testKexNegotiationResultIsUnmodifiable() {
		SshdSessionContext context = SshdSessionContext.builder().build();

		assertThrows(UnsupportedOperationException.class,
				() -> context.getKexNegotiationResult()
						.put(KexProposalOption.ALGORITHMS, "kex"));
	}

	@Test
	public void testGetNegotiatedKexParameterReturnsNullForNullKey() {
		SshdSessionContext context = SshdSessionContext.builder().build();

		assertNull(context.getNegotiatedKexParameter(null));
	}
}
