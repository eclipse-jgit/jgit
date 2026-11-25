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

import java.util.List;
import java.util.Map;

/**
 * Listener notified of read-only lifecycle, identification, key-exchange
 * negotiation, disconnect, and exception events for SSH sessions created by
 * {@link SshdSessionFactory}. Mirrors Apache MINA sshd's
 * {@code SessionListener} callbacks using JGit and JDK types only.
 * Implementations should be quick and non-blocking because callbacks are
 * invoked synchronously on SSH I/O or connection threads.
 *
 * @since 8.0
 */
public interface SshdSessionListener {

	/**
	 * SSH session milestone events reported via
	 * {@link #sessionEvent(SshdSessionContext, Event)}.
	 */
	enum Event {
		/**
		 * Fired at the end of a key exchange once both parties have handled the
		 * peer's {@code SSH_MSG_NEWKEYS} message.
		 */
		KEY_ESTABLISHED,
		/** Fired when the session is fully authenticated. */
		AUTHENTICATED,
		/**
		 * Fired at the end of KEX negotiation, once both proposals have been
		 * handled and key exchange is initialized.
		 */
		KEX_COMPLETED
	}

	/**
	 * An initial session connection has been established. Note that when this
	 * callback is invoked the session is not yet fully initialized.
	 *
	 * @param context
	 *            read-only snapshot of the established SSH session
	 */
	default void sessionEstablished(SshdSessionContext context) {
		// Default no-op
	}

	/**
	 * A new session has just been created.
	 *
	 * @param context
	 *            read-only snapshot of the created SSH session
	 */
	default void sessionCreated(SshdSessionContext context) {
		// Default no-op
	}

	/**
	 * About to send SSH identification to the peer (RFC 4253 section 4.2).
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param version
	 *            resolved identification version
	 * @param extraLines
	 *            extra data preceding the identification to be sent
	 */
	default void sessionPeerIdentificationSend(SshdSessionContext context,
			String version, List<String> extraLines) {
		// Default no-op
	}

	/**
	 * Read a line as part of the initial peer identification (RFC 4253 section
	 * 4.2).
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param line
	 *            data read so far (may not be a full line or may be repeated
	 *            due to packet segmentation and re-assembly)
	 * @param extraLines
	 *            previous lines before this one (may be repeated due to packet
	 *            segmentation and re-assembly)
	 */
	default void sessionPeerIdentificationLine(SshdSessionContext context,
			String line, List<String> extraLines) {
		// Default no-op
	}

	/**
	 * The peer's identification version was received (RFC 4253 section 4.2).
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param version
	 *            retrieved identification version
	 * @param extraLines
	 *            extra data preceding the identification
	 */
	default void sessionPeerIdentificationReceived(SshdSessionContext context,
			String version, List<String> extraLines) {
		// Default no-op
	}

	/**
	 * Invoked when the local SSH key-exchange proposal is created, exposed as a
	 * read-only snapshot.
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param proposal
	 *            unmodifiable snapshot of proposals to be sent to the peer
	 */
	default void sessionNegotiationOptionsCreated(SshdSessionContext context,
			Map<KexProposalOption, String> proposal) {
		// Default no-op
	}

	/**
	 * Signals the start of key-exchange negotiation options handling.
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param clientProposal
	 *            client proposal options (unmodifiable)
	 * @param serverProposal
	 *            server proposal options (unmodifiable)
	 */
	default void sessionNegotiationStart(SshdSessionContext context,
			Map<KexProposalOption, String> clientProposal,
			Map<KexProposalOption, String> serverProposal) {
		// Default no-op
	}

	/**
	 * Signals the end of key-exchange negotiation options handling.
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param clientProposal
	 *            client proposal options (unmodifiable)
	 * @param serverProposal
	 *            server proposal options (unmodifiable)
	 * @param negotiatedOptions
	 *            successfully negotiated options so far - even if an exception
	 *            occurred (unmodifiable)
	 * @param reason
	 *            negotiation end reason - {@code null} if successful
	 */
	default void sessionNegotiationEnd(SshdSessionContext context,
			Map<KexProposalOption, String> clientProposal,
			Map<KexProposalOption, String> serverProposal,
			Map<KexProposalOption, String> negotiatedOptions,
			Throwable reason) {
		// Default no-op
	}

	/**
	 * An SSH session milestone {@link Event} has been triggered.
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param event
	 *            generated {@link Event}
	 */
	default void sessionEvent(SshdSessionContext context, Event event) {
		// Default no-op
	}

	/**
	 * An exception was caught and the session will be closed (if not already
	 * so). There is no guarantee whether {@link #sessionClosed} has already
	 * been called or will be called subsequently.
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param t
	 *            caught exception
	 */
	default void sessionException(SshdSessionContext context, Throwable t) {
		// Default no-op
	}

	/**
	 * Invoked when an {@code SSH_MSG_DISCONNECT} message was sent or received
	 * (RFC 4253 section 11.1).
	 *
	 * @param context
	 *            read-only snapshot of the SSH session
	 * @param reason
	 *            signaled RFC 4253 reason code
	 * @param msg
	 *            provided description message (may be empty)
	 * @param language
	 *            language tag indicator (may be empty)
	 * @param initiator
	 *            {@code true} if the session is the sender of the disconnect
	 */
	default void sessionDisconnect(SshdSessionContext context, int reason,
			String msg, String language, boolean initiator) {
		// Default no-op
	}

	/**
	 * The SSH session has been closed.
	 *
	 * @param context
	 *            read-only snapshot of the closed SSH session
	 */
	default void sessionClosed(SshdSessionContext context) {
		// Default no-op
	}
}
