/*
 * Copyright (C) 2021, Thomas Wolf <thomas.wolf@paranor.ch> and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.MessageFormat;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jgit.internal.JGitText;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class IOTest {

	private static final byte[] DATA = "abcdefghijklmnopqrstuvwxyz"
			.getBytes(StandardCharsets.US_ASCII);

	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	private byte[] initBuffer(int size) {
		byte[] buffer = new byte[size];
		for (int i = 0; i < size; i++) {
			buffer[i] = (byte) ('0' + (i % 10));
		}
		return buffer;
	}

	private int read(byte[] buffer, int from) throws IOException {
		try (InputStream in = new ByteArrayInputStream(DATA)) {
			return IO.readFully(in, buffer, from);
		}
	}

	@Test
	public void readFullyBufferShorter() throws Exception {
		byte[] buffer = initBuffer(9);
		int length = read(buffer, 0);
		assertEquals(buffer.length, length);
		assertArrayEquals(buffer, Arrays.copyOfRange(DATA, 0, length));
	}

	@Test
	public void readFullyBufferLonger() throws Exception {
		byte[] buffer = initBuffer(50);
		byte[] initial = Arrays.copyOf(buffer, buffer.length);
		int length = read(buffer, 0);
		assertEquals(DATA.length, length);
		assertArrayEquals(Arrays.copyOfRange(buffer, 0, length), DATA);
		assertArrayEquals(Arrays.copyOfRange(buffer, length, buffer.length),
				Arrays.copyOfRange(initial, length, initial.length));
	}

	@Test
	public void readFullyBufferShorterOffset() throws Exception {
		byte[] buffer = initBuffer(9);
		byte[] initial = Arrays.copyOf(buffer, buffer.length);
		int length = read(buffer, 6);
		assertEquals(3, length);
		assertArrayEquals(Arrays.copyOfRange(buffer, 0, 6),
				Arrays.copyOfRange(initial, 0, 6));
		assertArrayEquals(Arrays.copyOfRange(buffer, 6, buffer.length),
				Arrays.copyOfRange(DATA, 0, 3));
	}

	@Test
	public void readFullyBufferLongerOffset() throws Exception {
		byte[] buffer = initBuffer(50);
		byte[] initial = Arrays.copyOf(buffer, buffer.length);
		int length = read(buffer, 40);
		assertEquals(10, length);
		assertArrayEquals(Arrays.copyOfRange(buffer, 0, 40),
				Arrays.copyOfRange(initial, 0, 40));
		assertArrayEquals(Arrays.copyOfRange(buffer, 40, buffer.length),
				Arrays.copyOfRange(DATA, 0, 10));
	}

	@Test
	public void readFullyFileExactlyAtLimit() throws Exception {
		File f = tmp.newFile();
		Files.write(f.toPath(), DATA);
		assertArrayEquals(DATA, IO.readFully(f, DATA.length));
	}

	@Test
	public void readFullyFileOverLimit() throws Exception {
		File f = tmp.newFile();
		Files.write(f.toPath(), DATA);
		IOException e = assertThrows(IOException.class,
				() -> IO.readFully(f, DATA.length - 1));
		assertEquals(MessageFormat.format(JGitText.get().fileIsTooLarge, f),
				e.getMessage());
	}

	/**
	 * A file below the limit must never be reported as too large, even if
	 * another process appends to it while it is being read (as git does with
	 * reflogs, see https://github.com/eclipse-jgit/jgit/issues/336).
	 */
	@Test(timeout = 10_000)
	public void readFullyFileGrowingConcurrently() throws Exception {
		File f = tmp.newFile();
		AtomicBoolean stop = new AtomicBoolean();
		AtomicReference<Throwable> writerError = new AtomicReference<>();
		Thread writer = new Thread(() -> {
			try (FileOutputStream out = new FileOutputStream(f, true)) {
				long written = 0;
				while (!stop.get()) {
					out.write(DATA);
					written += DATA.length;
					if (written > 64 * 1024) {
						// Keep it small; truncation can't cause the error
						out.getChannel().truncate(0);
						written = 0;
					}
				}
			} catch (Throwable e) {
				writerError.set(e);
			}
		}, "IOTest-appender");
		writer.start();
		try {
			long end = System.nanoTime() + 1_000_000_000L;
			while (System.nanoTime() < end && writerError.get() == null) {
				// Limit is never reached: the file stays far below it.
				IO.readFully(f, Integer.MAX_VALUE);
			}
		} finally {
			stop.set(true);
			writer.join();
		}
		if (writerError.get() != null) {
			throw new AssertionError(writerError.get());
		}
	}
}
