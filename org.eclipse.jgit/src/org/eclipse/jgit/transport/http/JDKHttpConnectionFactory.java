/*
 * Copyright (C) 2013, 2020 Christian Halstrick <christian.halstrick@sap.com> and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.transport.http;

import java.io.IOException;
import java.net.Proxy;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.text.MessageFormat;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;

import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.internal.transport.http.DelegatingSSLSocketFactory;
import org.eclipse.jgit.util.HttpSupport;

/**
 * A factory returning instances of
 * {@link org.eclipse.jgit.transport.http.JDKHttpConnection}
 *
 * @since 3.3
 */
public class JDKHttpConnectionFactory implements HttpConnectionFactory2 {

	@Nullable
	private final SSLSocketFactory customSslSocketFactory;

	/**
	 * Creates a factory using the JDK defaults for verified HTTPS connections.
	 */
	public JDKHttpConnectionFactory() {
		this(null);
	}

	/**
	 * Creates a factory that applies {@code sslSocketFactory} to verified HTTPS
	 * connections ({@code sslVerify == true}).
	 * <p>
	 * Connections with {@code sslVerify == false} continue to use an internal
	 * trust-all {@link SSLContext} rather than {@code sslSocketFactory}. The
	 * same {@code sslSocketFactory} instance is shared across all
	 * {@link HttpConnectionFactory2.GitSession}s created by this factory and
	 * must therefore be thread-safe.
	 *
	 * @param sslSocketFactory
	 *            custom {@link SSLSocketFactory} for verified HTTPS
	 *            connections, or {@code null} to use the JDK defaults
	 * @since 8.1
	 */
	public JDKHttpConnectionFactory(
			@Nullable SSLSocketFactory sslSocketFactory) {
		this.customSslSocketFactory = sslSocketFactory;
	}

	@Override
	public HttpConnection create(URL url) throws IOException {
		return new JDKHttpConnection(url);
	}

	@Override
	public HttpConnection create(URL url, Proxy proxy)
			throws IOException {
		return new JDKHttpConnection(url, proxy);
	}

	@Override
	public GitSession newSession() {
		return new JdkConnectionSession(customSslSocketFactory);
	}

	private static class JdkConnectionSession implements GitSession {

		@Nullable
		private final SSLSocketFactory customSslSocketFactory;

		private SSLContext securityContext;

		private SSLSocketFactory socketFactory;

		JdkConnectionSession(
				@Nullable SSLSocketFactory customSslSocketFactory) {
			this.customSslSocketFactory = customSslSocketFactory;
		}

		@Override
		public JDKHttpConnection configure(HttpConnection connection,
				boolean sslVerify) throws GeneralSecurityException {
			if (!(connection instanceof JDKHttpConnection)) {
				throw new IllegalArgumentException(MessageFormat.format(
						JGitText.get().httpWrongConnectionType,
						JDKHttpConnection.class.getName(),
						connection.getClass().getName()));
			}
			JDKHttpConnection conn = (JDKHttpConnection) connection;
			String scheme = conn.getURL().getProtocol();
			if (!"https".equals(scheme)) { //$NON-NLS-1$
				return conn;
			}
			if (sslVerify) {
				if (customSslSocketFactory != null) {
					((HttpsURLConnection) conn.wrappedUrlConnection)
							.setSSLSocketFactory(customSslSocketFactory);
				}
				return conn;
			}
			if (securityContext == null) {
				securityContext = SSLContext.getInstance("TLS"); //$NON-NLS-1$
				TrustManager[] trustAllCerts = {
						new NoCheckX509TrustManager() };
				securityContext.init(null, trustAllCerts, null);
				socketFactory = new DelegatingSSLSocketFactory(
						securityContext.getSocketFactory()) {

					@Override
					protected void configure(SSLSocket socket) {
						HttpSupport.configureTLS(socket);
					}
				};
			}
			conn.setHostnameVerifier((name, session) -> true);
			((HttpsURLConnection) conn.wrappedUrlConnection)
					.setSSLSocketFactory(socketFactory);
			return conn;
		}

		@Override
		public void close() {
			securityContext = null;
			socketFactory = null;
		}
	}

}
