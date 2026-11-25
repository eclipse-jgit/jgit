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

import java.net.SocketAddress;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Read-only snapshot of an SSH session's identity, endpoints, protocol
 * versions, negotiated key-exchange parameters, and state at the time a
 * {@link SshdSessionListener} event was emitted. Mirrors the read-only metadata
 * of Apache MINA sshd's {@code SessionContext} and {@code ClientSession}
 * without exposing Apache MINA sshd types.
 *
 * @since 8.1
 */
public final class SshdSessionContext {

	private final SocketAddress connectAddress;

	private final SocketAddress localAddress;

	private final SocketAddress remoteAddress;

	private final String username;

	private final String clientVersion;

	private final String serverVersion;

	private final byte[] sessionId;

	private final Map<KexProposalOption, String> kexNegotiationResult;

	private final boolean authenticated;

	private final boolean open;

	private SshdSessionContext(Builder builder) {
		this.connectAddress = builder.connectAddress;
		this.localAddress = builder.localAddress;
		this.remoteAddress = builder.remoteAddress;
		this.username = builder.username;
		this.clientVersion = builder.clientVersion;
		this.serverVersion = builder.serverVersion;
		this.sessionId = builder.sessionId != null ? builder.sessionId.clone()
				: null;
		this.kexNegotiationResult = Collections
				.unmodifiableMap(new EnumMap<>(builder.kexNegotiationResult));
		this.authenticated = builder.authenticated;
		this.open = builder.open;
	}

	/**
	 * Creates a new {@link Builder} for constructing an
	 * {@link SshdSessionContext} snapshot.
	 *
	 * @return a new {@link Builder}
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Returns the original address (after host configuration translation, if
	 * any) requested to connect. Contains the original host or address string
	 * that was used, which may differ from {@link #getRemoteAddress()}.
	 *
	 * @return the original requested {@link SocketAddress}, or {@code null} if
	 *         not available
	 */
	public SocketAddress getConnectAddress() {
		return connectAddress;
	}

	/**
	 * Returns the socket address of the local machine associated with this
	 * session.
	 *
	 * @return the local {@link SocketAddress}, or {@code null} if not available
	 */
	public SocketAddress getLocalAddress() {
		return localAddress;
	}

	/**
	 * Returns the socket address of the remote peer. For {@code ProxyJump}
	 * configurations this identifies the specific hop or target connection.
	 *
	 * @return the peer {@link SocketAddress}, or {@code null} if not available
	 */
	public SocketAddress getRemoteAddress() {
		return remoteAddress;
	}

	/**
	 * Returns the attached SSH username.
	 *
	 * @return the attached username - may be {@code null}/empty if not yet
	 *         initialized
	 */
	public String getUsername() {
		return username;
	}

	/**
	 * Returns the client SSH identification version for this session.
	 *
	 * @return the client version - may be {@code null}/empty if versions are
	 *         not yet exchanged
	 */
	public String getClientVersion() {
		return clientVersion;
	}

	/**
	 * Returns the server SSH identification version for this session.
	 *
	 * @return the server version - may be {@code null}/empty if versions are
	 *         not yet exchanged
	 */
	public String getServerVersion() {
		return serverVersion;
	}

	/**
	 * Returns a clone of the established session identifier.
	 *
	 * @return a clone of the established session identifier - {@code null} if
	 *         not yet established
	 */
	public byte[] getSessionId() {
		return sessionId != null ? sessionId.clone() : null;
	}

	/**
	 * Returns an unmodifiable map of the negotiated key-exchange parameters.
	 *
	 * @return unmodifiable map of negotiated key-exchange parameters (empty if
	 *         key exchange has not yet completed)
	 */
	public Map<KexProposalOption, String> getKexNegotiationResult() {
		return kexNegotiationResult;
	}

	/**
	 * Retrieves one of the negotiated values from the KEX stage.
	 *
	 * @param paramType
	 *            the requested {@link KexProposalOption} value - ignored if
	 *            {@code null}
	 * @return the negotiated parameter value - {@code null} if invalid
	 *         parameter or no negotiated value
	 */
	public String getNegotiatedKexParameter(KexProposalOption paramType) {
		return paramType != null ? getKexNegotiationResult().get(paramType)
				: null;
	}

	/**
	 * Returns whether the session has successfully completed the authentication
	 * phase.
	 *
	 * @return {@code true} if authenticated
	 */
	public boolean isAuthenticated() {
		return authenticated;
	}

	/**
	 * Returns whether the underlying session was open when this snapshot was
	 * taken.
	 *
	 * @return {@code true} if open
	 */
	public boolean isOpen() {
		return open;
	}

	/**
	 * Builder for {@link SshdSessionContext}.
	 */
	public static final class Builder {

		private SocketAddress connectAddress;

		private SocketAddress localAddress;

		private SocketAddress remoteAddress;

		private String username;

		private String clientVersion;

		private String serverVersion;

		private byte[] sessionId;

		private final EnumMap<KexProposalOption, String> kexNegotiationResult = new EnumMap<>(
				KexProposalOption.class);

		private boolean authenticated;

		private boolean open;

		private Builder() {
			// Use SshdSessionContext.builder()
		}

		/**
		 * Sets the original requested connect address.
		 *
		 * @param value
		 *            original requested {@link SocketAddress}, or {@code null}
		 * @return this {@link Builder}
		 */
		public Builder connectAddress(SocketAddress value) {
			this.connectAddress = value;
			return this;
		}

		/**
		 * Sets the local socket address.
		 *
		 * @param value
		 *            local {@link SocketAddress}, or {@code null}
		 * @return this {@link Builder}
		 */
		public Builder localAddress(SocketAddress value) {
			this.localAddress = value;
			return this;
		}

		/**
		 * Sets the remote peer socket address.
		 *
		 * @param value
		 *            remote peer {@link SocketAddress}, or {@code null}
		 * @return this {@link Builder}
		 */
		public Builder remoteAddress(SocketAddress value) {
			this.remoteAddress = value;
			return this;
		}

		/**
		 * Sets the attached SSH username.
		 *
		 * @param value
		 *            attached username, or {@code null}
		 * @return this {@link Builder}
		 */
		public Builder username(String value) {
			this.username = value;
			return this;
		}

		/**
		 * Sets the client SSH identification version.
		 *
		 * @param value
		 *            client identification version, or {@code null}
		 * @return this {@link Builder}
		 */
		public Builder clientVersion(String value) {
			this.clientVersion = value;
			return this;
		}

		/**
		 * Sets the server SSH identification version.
		 *
		 * @param value
		 *            server identification version, or {@code null}
		 * @return this {@link Builder}
		 */
		public Builder serverVersion(String value) {
			this.serverVersion = value;
			return this;
		}

		/**
		 * Sets the established session identifier (defensively copied).
		 *
		 * @param value
		 *            session identifier bytes, or {@code null}
		 * @return this {@link Builder}
		 */
		public Builder sessionId(byte[] value) {
			this.sessionId = value != null ? value.clone() : null;
			return this;
		}

		/**
		 * Sets the negotiated key-exchange parameters (copied on
		 * {@link #build()}).
		 *
		 * @param value
		 *            negotiated key-exchange parameters, or {@code null} to
		 *            clear
		 * @return this {@link Builder}
		 */
		public Builder kexNegotiationResult(
				Map<KexProposalOption, String> value) {
			this.kexNegotiationResult.clear();
			if (value != null) {
				this.kexNegotiationResult.putAll(value);
			}
			return this;
		}

		/**
		 * Sets whether the session is authenticated.
		 *
		 * @param value
		 *            {@code true} if authenticated
		 * @return this {@link Builder}
		 */
		public Builder authenticated(boolean value) {
			this.authenticated = value;
			return this;
		}

		/**
		 * Sets whether the session is open.
		 *
		 * @param value
		 *            {@code true} if open
		 * @return this {@link Builder}
		 */
		public Builder open(boolean value) {
			this.open = value;
			return this;
		}

		/**
		 * Builds an immutable {@link SshdSessionContext} snapshot.
		 *
		 * @return the built {@link SshdSessionContext}
		 */
		public SshdSessionContext build() {
			return new SshdSessionContext(this);
		}
	}
}
