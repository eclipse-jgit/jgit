/*
 * Copyright (C) 2026 Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.transport.http;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import org.eclipse.jgit.transport.http.HttpConnectionFactory2.GitSession;
import org.junit.Test;

/**
 * Tests for {@link JDKHttpConnectionFactory}.
 */
public class JDKHttpConnectionFactoryTest {

	@Test
	public void testVerifiedHttpsUsesCustomSSLSocketFactory() throws Exception {
		try (ServerSocket server = startSelfSignedHttpsServer()) {
			JDKHttpConnectionFactory factory = new JDKHttpConnectionFactory(
					trustAllSocketFactory());
			GitSession session = factory.newSession();
			HttpConnection connection = factory.create(httpsUrl(server));
			session.configure(connection, /* sslVerify= */ true);

			assertEquals(HttpConnection.HTTP_OK, connection.getResponseCode());
		}
	}

	@Test
	public void testVerifiedHttpsWithDefaultConstructorRejectsUntrustedCertificate()
			throws Exception {
		try (ServerSocket server = startSelfSignedHttpsServer()) {
			JDKHttpConnectionFactory factory = new JDKHttpConnectionFactory();
			GitSession session = factory.newSession();
			HttpConnection connection = factory.create(httpsUrl(server));
			session.configure(connection, /* sslVerify= */ true);

			assertThrows(SSLHandshakeException.class, connection::connect);
		}
	}

	@Test
	public void testHttpsWithSslVerifyFalseIgnoresCustomSSLSocketFactory()
			throws Exception {
		try (ServerSocket server = startSelfSignedHttpsServer()) {
			JDKHttpConnectionFactory factory = new JDKHttpConnectionFactory(
					rejectAllSocketFactory());
			GitSession session = factory.newSession();
			HttpConnection connection = factory.create(httpsUrl(server));
			session.configure(connection, /* sslVerify= */ false);

			assertEquals(HttpConnection.HTTP_OK, connection.getResponseCode());
		}
	}

	@Test
	public void testPlainHttpIgnoresCustomSSLSocketFactory() throws Exception {
		try (ServerSocket server = startPlainHttpServer()) {
			JDKHttpConnectionFactory factory = new JDKHttpConnectionFactory(
					rejectAllSocketFactory());
			GitSession session = factory.newSession();
			HttpConnection connection = factory.create(httpUrl(server));
			session.configure(connection, /* sslVerify= */ true);

			assertEquals(HttpConnection.HTTP_OK, connection.getResponseCode());
		}
	}

	private static URL httpsUrl(ServerSocket server) throws IOException {
		return URI.create(
				"https://127.0.0.1:" + server.getLocalPort() + "/repo.git")
				.toURL();
	}

	private static URL httpUrl(ServerSocket server) throws IOException {
		return URI.create(
				"http://127.0.0.1:" + server.getLocalPort() + "/repo.git")
				.toURL();
	}

	private static SSLSocketFactory trustAllSocketFactory() throws Exception {
		SSLContext context = SSLContext.getInstance("TLS");
		context.init(null, new TrustManager[] { new X509TrustManager() {
			@Override
			public void checkClientTrusted(X509Certificate[] chain,
					String authType) {
				// Trust all certificates
			}

			@Override
			public void checkServerTrusted(X509Certificate[] chain,
					String authType) {
				// Trust all certificates
			}

			@Override
			public X509Certificate[] getAcceptedIssuers() {
				return new X509Certificate[0];
			}
		} }, null);
		return context.getSocketFactory();
	}

	private static SSLSocketFactory rejectAllSocketFactory() throws Exception {
		SSLContext context = SSLContext.getInstance("TLS");
		context.init(null, new TrustManager[] { new X509TrustManager() {
			@Override
			public void checkClientTrusted(X509Certificate[] chain,
					String authType) throws CertificateException {
				throw new CertificateException("rejected");
			}

			@Override
			public void checkServerTrusted(X509Certificate[] chain,
					String authType) throws CertificateException {
				throw new CertificateException("rejected");
			}

			@Override
			public X509Certificate[] getAcceptedIssuers() {
				return new X509Certificate[0];
			}
		} }, null);
		return context.getSocketFactory();
	}

	private static ServerSocket startPlainHttpServer() throws IOException {
		return bindAndServeHttp200(new ServerSocket());
	}

	private static ServerSocket startSelfSignedHttpsServer() throws Exception {
		char[] password = "changeit".toCharArray();
		KeyStore keyStore = generateSelfSignedKeyStore(password);
		KeyManagerFactory kmf = KeyManagerFactory
				.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		kmf.init(keyStore, password);
		SSLContext context = SSLContext.getInstance("TLS");
		context.init(kmf.getKeyManagers(), null, null);
		return bindAndServeHttp200(
				context.getServerSocketFactory().createServerSocket());
	}

	private static ServerSocket bindAndServeHttp200(ServerSocket server)
			throws IOException {
		server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
		byte[] response = ("HTTP/1.1 200 OK\r\n"
				+ "Content-Length: 0\r\nConnection: close\r\n\r\n")
				.getBytes(UTF_8);
		Thread.ofVirtual().start(() -> {
			while (!server.isClosed()) {
				try (Socket client = server.accept()) {
					BufferedReader in = new BufferedReader(
							new InputStreamReader(client.getInputStream(),
									UTF_8));
					for (String line = in.readLine(); line != null
							&& !line.isEmpty(); line = in.readLine()) {
						// Drain HTTP request headers
					}
					client.getOutputStream().write(response);
				} catch (IOException ignored) {
					// Expected on rejected TLS handshake or shutdown
				}
			}
		});
		return server;
	}

	private static KeyStore generateSelfSignedKeyStore(char[] password)
			throws Exception {
		Path tempDir = Files.createTempDirectory("jgit-https-test");
		Path keyStorePath = tempDir.resolve("keystore.p12");
		try {
			Path keytool = Path.of(System.getProperty("java.home"), "bin",
					"keytool");
			Process process = new ProcessBuilder(keytool.toString(),
					"-genkeypair", "-storetype", "PKCS12", "-keystore",
					keyStorePath.toString(), "-storepass", new String(password),
					"-keypass", new String(password), "-keyalg", "RSA",
					"-dname", "CN=localhost", "-ext", "san=ip:127.0.0.1")
					.redirectErrorStream(true).start();
			process.getOutputStream().close();
			String output = new String(process.getInputStream().readAllBytes(),
					UTF_8);
			if (process.waitFor() != 0) {
				throw new IOException("keytool failed: " + output);
			}
			return KeyStore.getInstance(keyStorePath.toFile(), password);
		} finally {
			Files.deleteIfExists(keyStorePath);
			Files.deleteIfExists(tempDir);
		}
	}
}
