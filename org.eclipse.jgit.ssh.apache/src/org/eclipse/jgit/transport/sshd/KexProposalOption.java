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

/**
 * Key-exchange proposal categories defined by RFC 4253 section 7.1, matching
 * Apache MINA sshd's {@code KexProposalOption}.
 *
 * @since 8.1
 */
public enum KexProposalOption {
	/** Key-exchange algorithms ({@code kex_algorithms}). */
	ALGORITHMS,
	/** Server host key algorithms ({@code server_host_key_algorithms}). */
	SERVERKEYS,
	/**
	 * Client-to-server ciphers
	 * ({@code encryption_algorithms_client_to_server}).
	 */
	C2SENC,
	/**
	 * Server-to-client ciphers
	 * ({@code encryption_algorithms_server_to_client}).
	 */
	S2CENC,
	/** Client-to-server MACs ({@code mac_algorithms_client_to_server}). */
	C2SMAC,
	/** Server-to-client MACs ({@code mac_algorithms_server_to_client}). */
	S2CMAC,
	/**
	 * Client-to-server compression
	 * ({@code compression_algorithms_client_to_server}).
	 */
	C2SCOMP,
	/**
	 * Server-to-client compression
	 * ({@code compression_algorithms_server_to_client}).
	 */
	S2CCOMP,
	/**
	 * Client-to-server languages ({@code languages_client_to_server}).
	 */
	C2SLANG,
	/**
	 * Server-to-client languages ({@code languages_server_to_client}).
	 */
	S2CLANG
}
