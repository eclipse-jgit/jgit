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

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

import org.eclipse.jgit.transport.sshd.KexProposalOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts Apache MINA sshd {@code KexProposalOption} values into JGit's
 * {@link KexProposalOption} without exposing Apache MINA sshd types.
 */
final class KexProposalOptionConverter {

	private static final Logger LOG = LoggerFactory
			.getLogger(KexProposalOptionConverter.class);

	private KexProposalOptionConverter() {
		// No instantiation
	}

	static KexProposalOption fromApache(
			org.apache.sshd.common.kex.KexProposalOption option) {
		return switch (option) {
		case ALGORITHMS -> KexProposalOption.ALGORITHMS;
		case SERVERKEYS -> KexProposalOption.SERVERKEYS;
		case C2SENC -> KexProposalOption.C2SENC;
		case S2CENC -> KexProposalOption.S2CENC;
		case C2SMAC -> KexProposalOption.C2SMAC;
		case S2CMAC -> KexProposalOption.S2CMAC;
		case C2SCOMP -> KexProposalOption.C2SCOMP;
		case S2CCOMP -> KexProposalOption.S2CCOMP;
		case C2SLANG -> KexProposalOption.C2SLANG;
		case S2CLANG -> KexProposalOption.S2CLANG;
		case null -> null;
		default -> {
			LOG.warn("Unrecognized Apache SSHD KEX proposal option: {}", //$NON-NLS-1$
					option);
			yield null;
		}
		};
	}

	static Map<KexProposalOption, String> fromApacheMap(
			Map<org.apache.sshd.common.kex.KexProposalOption, String> source) {
		if (source == null) {
			return null;
		}
		Map<KexProposalOption, String> mapped = new EnumMap<>(
				KexProposalOption.class);
		source.forEach((key, value) -> {
			KexProposalOption option = fromApache(key);
			if (option != null) {
				mapped.put(option, value);
			}
		});
		return Collections.unmodifiableMap(mapped);
	}
}
