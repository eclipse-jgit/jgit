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
import java.util.function.Consumer;

import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.session.Session;
import org.apache.sshd.common.session.SessionListener;
import org.eclipse.jgit.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridges Apache MINA sshd {@link SessionListener} callbacks to a public
 * {@link SshdSessionListener} without exposing Apache MINA sshd types.
 */
final class SshdSessionListenerAdapter implements SessionListener {

	private static final Logger LOG = LoggerFactory
			.getLogger(SshdSessionListenerAdapter.class);

	@NonNull
	private final SshdSessionListener listener;

	SshdSessionListenerAdapter(@NonNull SshdSessionListener listener) {
		this.listener = listener;
	}

	@Override
	public void sessionEstablished(Session session) {
		dispatch(session, ctx -> listener.sessionEstablished(ctx));
	}

	@Override
	public void sessionCreated(Session session) {
		dispatch(session, ctx -> listener.sessionCreated(ctx));
	}

	@Override
	public void sessionPeerIdentificationSend(Session session, String version,
			List<String> extraLines) {
		dispatch(session, ctx -> listener.sessionPeerIdentificationSend(ctx,
				version, extraLines));
	}

	@Override
	public void sessionPeerIdentificationLine(Session session, String line,
			List<String> extraLines) {
		dispatch(session, ctx -> listener.sessionPeerIdentificationLine(ctx,
				line, extraLines));
	}

	@Override
	public void sessionPeerIdentificationReceived(Session session,
			String version, List<String> extraLines) {
		dispatch(session, ctx -> listener.sessionPeerIdentificationReceived(ctx,
				version, extraLines));
	}

	@Override
	public void sessionNegotiationOptionsCreated(Session session,
			Map<org.apache.sshd.common.kex.KexProposalOption, String> proposal) {
		dispatch(session, ctx -> listener.sessionNegotiationOptionsCreated(ctx,
				KexProposalOptionConverter.fromApacheMap(proposal)));
	}

	@Override
	public void sessionNegotiationStart(Session session,
			Map<org.apache.sshd.common.kex.KexProposalOption, String> clientProposal,
			Map<org.apache.sshd.common.kex.KexProposalOption, String> serverProposal) {
		dispatch(session, ctx -> listener.sessionNegotiationStart(ctx,
				KexProposalOptionConverter.fromApacheMap(clientProposal),
				KexProposalOptionConverter.fromApacheMap(serverProposal)));
	}

	@Override
	public void sessionNegotiationEnd(Session session,
			Map<org.apache.sshd.common.kex.KexProposalOption, String> clientProposal,
			Map<org.apache.sshd.common.kex.KexProposalOption, String> serverProposal,
			Map<org.apache.sshd.common.kex.KexProposalOption, String> negotiatedOptions,
			Throwable reason) {
		dispatch(session, ctx -> listener.sessionNegotiationEnd(ctx,
				KexProposalOptionConverter.fromApacheMap(clientProposal),
				KexProposalOptionConverter.fromApacheMap(serverProposal),
				KexProposalOptionConverter.fromApacheMap(negotiatedOptions),
				reason));
	}

	@Override
	public void sessionEvent(Session session, Event event) {
		SshdSessionListener.Event mapped = SshdSessionListenerEventConverter
				.fromApache(event);
		if (mapped != null) {
			dispatch(session, ctx -> listener.sessionEvent(ctx, mapped));
		}
	}

	@Override
	public void sessionException(Session session, Throwable t) {
		dispatch(session, ctx -> listener.sessionException(ctx, t));
	}

	@Override
	public void sessionDisconnect(Session session, int reason, String msg,
			String language, boolean initiator) {
		dispatch(session, ctx -> listener.sessionDisconnect(ctx, reason, msg,
				language, initiator));
	}

	@Override
	public void sessionClosed(Session session) {
		dispatch(session, ctx -> listener.sessionClosed(ctx));
	}

	private void dispatch(Session session,
			Consumer<SshdSessionContext> action) {
		if (!(session instanceof ClientSession clientSession)) {
			LOG.warn("Expected ClientSession, got {}", //$NON-NLS-1$
					session != null ? session.getClass().getName() : "null"); //$NON-NLS-1$
			return;
		}
		action.accept(SshdSessionContextConverter.fromApache(clientSession));
	}
}
