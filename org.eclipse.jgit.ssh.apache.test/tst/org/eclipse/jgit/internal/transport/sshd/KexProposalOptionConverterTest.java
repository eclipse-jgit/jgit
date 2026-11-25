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
import static org.junit.Assert.assertThrows;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;

import org.eclipse.jgit.transport.sshd.KexProposalOption;
import org.junit.Test;

/**
 * Unit tests for {@link KexProposalOptionConverter}.
 */
public class KexProposalOptionConverterTest {

	private static final String KEX_ALGORITHM = "mlkem768x25519-sha256";

	private static final String HOST_KEY_ALGORITHM = "ssh-ed25519";

	@Test
	public void testFromApacheMapsAllOptions() {
		Map<org.apache.sshd.common.kex.KexProposalOption, KexProposalOption> expected = Map
				.ofEntries(Map.entry(
						org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						KexProposalOption.ALGORITHMS),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.SERVERKEYS,
								KexProposalOption.SERVERKEYS),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.C2SENC,
								KexProposalOption.C2SENC),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.S2CENC,
								KexProposalOption.S2CENC),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.C2SMAC,
								KexProposalOption.C2SMAC),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.S2CMAC,
								KexProposalOption.S2CMAC),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.C2SCOMP,
								KexProposalOption.C2SCOMP),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.S2CCOMP,
								KexProposalOption.S2CCOMP),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.C2SLANG,
								KexProposalOption.C2SLANG),
						Map.entry(
								org.apache.sshd.common.kex.KexProposalOption.S2CLANG,
								KexProposalOption.S2CLANG));

		assertEquals(
				EnumSet.allOf(
						org.apache.sshd.common.kex.KexProposalOption.class),
				expected.keySet());
		assertEquals(EnumSet.allOf(KexProposalOption.class),
				EnumSet.copyOf(expected.values()));
		expected.forEach((apache, jgit) -> assertEquals(jgit,
				KexProposalOptionConverter.fromApache(apache)));
	}

	@Test
	public void testFromApacheReturnsNullForNull() {
		assertNull(KexProposalOptionConverter.fromApache(null));
	}

	@Test
	public void testFromApacheMapReturnsNullForNull() {
		assertNull(KexProposalOptionConverter.fromApacheMap(null));
	}

	@Test
	public void testFromApacheMapConvertsEntries() {
		assertEquals(
				Map.of(KexProposalOption.ALGORITHMS, KEX_ALGORITHM,
						KexProposalOption.SERVERKEYS, HOST_KEY_ALGORITHM),
				KexProposalOptionConverter.fromApacheMap(Map.of(
						org.apache.sshd.common.kex.KexProposalOption.ALGORITHMS,
						KEX_ALGORITHM,
						org.apache.sshd.common.kex.KexProposalOption.SERVERKEYS,
						HOST_KEY_ALGORITHM)));
	}

	@Test
	public void testFromApacheMapSkipsNullKeys() {
		assertEquals(Map.of(), KexProposalOptionConverter
				.fromApacheMap(Collections.singletonMap(null, "ignored")));
	}

	@Test
	public void testFromApacheMapReturnsUnmodifiableMap() {
		Map<KexProposalOption, String> converted = KexProposalOptionConverter
				.fromApacheMap(Map.of());

		assertThrows(UnsupportedOperationException.class,
				() -> converted.put(KexProposalOption.C2SENC, "aes256-gcm"));
	}
}
