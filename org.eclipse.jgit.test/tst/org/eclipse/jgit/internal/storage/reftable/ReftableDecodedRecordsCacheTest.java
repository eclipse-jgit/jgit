/*
 * Copyright (C) 2026, Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.reftable;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.eclipse.jgit.lib.Constants.R_HEADS;
import static org.eclipse.jgit.lib.Ref.Storage.PACKED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

import org.eclipse.jgit.internal.storage.io.BlockSource;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectIdRef;
import org.eclipse.jgit.lib.Ref;
import org.junit.Test;

public class ReftableDecodedRecordsCacheTest {
	private static final String MASTER = R_HEADS + "master";

	private static final String NEXT = R_HEADS + "next";

	@Test
	public void coldCompactionDoesNotPopulateCache() throws IOException {
		GuardedSource source = new GuardedSource(
				write(ref(MASTER, 1), ref(NEXT, 2)));
		try (ReftableReader reader = new ReftableReader(source, true)) {
			ReftableCompactor compactor = new ReftableCompactor(
					new ByteArrayOutputStream());
			compactor.addAll(List.of(reader));
			compactor.compact();
			source.forbidReads();
			assertThrows(IOException.class, reader::allRefs);
		}
	}

	@Test
	public void warmCompactionReusesCachedRecords() throws IOException {
		List<Ref> refs = List.of(ref(MASTER, 1), ref(NEXT, 2));
		GuardedSource source = new GuardedSource(write(refs));
		try (ReftableReader reader = new ReftableReader(source, true)) {
			assertScan(refs, reader);
			source.forbidReads();
			ReftableCompactor compactor = new ReftableCompactor(
					new ByteArrayOutputStream());
			compactor.addAll(List.of(reader));
			compactor.compact();
		}
	}

	@Test
	public void mixedNamesStayCachedWithByteMatching() throws IOException {
		String prefix = R_HEADS + "Straße/";
		String replacement = R_HEADS + "Stra\ufffde/";
		Ref utf8 = ref(prefix + "000042", 1);
		Ref latin1 = ref(prefix + "000042", 2);
		Ref literalReplacement = ref(replacement + "000042", 3);
		ReftableConfig config = new ReftableConfig();
		config.setRestartInterval(1);
		ByteArrayOutputStream buffer = new ByteArrayOutputStream();
		new ReftableWriter(buffer).setConfig(config).begin()
				.sortAndWriteRefs(List.of(utf8,
						ref(R_HEADS + "Straà/000042", 2), literalReplacement))
				.finish();
		byte[] bytes = buffer.toByteArray();
		replaceBytes(bytes, "à".getBytes(UTF_8),
				new byte[] { (byte) 0xdf, 'e' });
		GuardedSource source = new GuardedSource(bytes);
		try (ReftableReader reader = new ReftableReader(source, true)) {
			List<Ref> refs = List.of(utf8, latin1, literalReplacement);
			assertScan(refs, reader);
			source.forbidReads();
			assertScan(refs, reader);
			assertEquals(id(1), reader.exactRef(utf8.getName()).getObjectId());
			assertEquals(id(3), reader.exactRef(literalReplacement.getName())
					.getObjectId());
			assertNull(reader.exactRef(R_HEADS + "missing"));
			try (RefCursor rc = reader
					.seekRefsWithPrefix(R_HEADS + "missing")) {
				assertFalse(rc.next());
			}
			try (RefCursor rc = reader.seekRefsWithPrefix(prefix)) {
				assertTrue(rc.next());
				assertEquals(id(1), rc.getRef().getObjectId());
				assertFalse(rc.next());
			}
			try (RefCursor rc = reader.seekRefsWithPrefix(replacement)) {
				assertTrue(rc.next());
				assertEquals(id(3), rc.getRef().getObjectId());
				assertFalse(rc.next());
			}
			try (RefCursor rc = reader.allRefs()) {
				rc.seekPastPrefix(prefix);
				assertTrue(rc.next());
				assertEquals(id(2), rc.getRef().getObjectId());
				assertTrue(rc.next());
				assertEquals(id(3), rc.getRef().getObjectId());
				assertFalse(rc.next());
			}
		}
	}

	@Test
	public void rawNameDoesNotMatchDifferentUtf8Key() throws IOException {
		byte[] bytes = write(ref(R_HEADS + "z", 1));
		byte[] name = (R_HEADS + "z").getBytes(UTF_8);
		byte[] invalidName = name.clone();
		invalidName[invalidName.length - 1] = (byte) 0xff;
		replaceBytes(bytes, name, invalidName);
		try (ReftableReader reader = read(bytes)) {
			assertNull(reader.exactRef(R_HEADS + "\u00ff"));
			assertScan(List.of(ref(R_HEADS + "\u00ff", 1)), reader);
			assertNull(reader.exactRef(R_HEADS + "\u00ff"));
		}
	}

	@Test
	public void independentScanCursors() throws IOException {
		try (ReftableReader reader = read(write(ref(MASTER, 1), ref(NEXT, 2)));
				RefCursor first = reader.allRefs();
				RefCursor second = reader.allRefs()) {
			assertTrue(first.next());
			Ref master = first.getRef();
			assertTrue(first.next());
			assertEquals(NEXT, first.getRef().getName());
			assertTrue(second.next());
			assertSame(master, second.getRef());
			assertFalse(first.next());
			assertTrue(second.next());
			assertFalse(second.next());
		}
	}

	@Test
	public void seekAfterScanUsesByteOrder() throws IOException {
		Ref bmp = ref(R_HEADS + "\ue000", 1);
		Ref supplementary = ref(R_HEADS + "\ud800\udc00", 2);
		ReftableReader reader = read(write(bmp, supplementary));
		String malformedPrefix = R_HEADS + "\ud800";
		try (RefCursor rc = reader.seekRefsWithPrefix(malformedPrefix)) {
			assertFalse(rc.next());
		}
		assertScan(List.of(bmp, supplementary), reader);
		assertEquals(bmp.getObjectId(),
				reader.exactRef(bmp.getName()).getObjectId());
		assertEquals(supplementary.getObjectId(),
				reader.exactRef(supplementary.getName()).getObjectId());
		try (RefCursor rc = reader.seekRefsWithPrefix(malformedPrefix)) {
			assertFalse(rc.next());
		}
		try (RefCursor rc = reader
				.seekRefsWithPrefix(R_HEADS + "\ud800\udc00")) {
			assertTrue(rc.next());
			assertEquals(supplementary.getName(), rc.getRef().getName());
			assertFalse(rc.next());
		}
		try (RefCursor rc = reader.allRefs()) {
			rc.seekPastPrefix(bmp.getName());
			assertTrue(rc.next());
			assertEquals(supplementary.getName(), rc.getRef().getName());
			assertFalse(rc.next());
			rc.seekPastPrefix(R_HEADS);
			assertFalse(rc.next());
		}
	}

	private static class GuardedSource extends BlockSource {
		private final BlockSource delegate;

		private boolean readsForbidden;

		GuardedSource(byte[] table) {
			delegate = BlockSource.from(table);
		}

		void forbidReads() {
			readsForbidden = true;
		}

		@Override
		public ByteBuffer read(long position, int blockSize)
				throws IOException {
			if (readsForbidden) {
				throw new IOException("Unexpected source read");
			}
			return delegate.read(position, blockSize);
		}

		@Override
		public long size() throws IOException {
			return delegate.size();
		}

		@Override
		public void close() {
			delegate.close();
		}
	}

	private static void assertScan(List<Ref> refs, Reftable t)
			throws IOException {
		try (RefCursor rc = t.allRefs()) {
			for (Ref exp : refs) {
				assertTrue("has " + exp.getName(), rc.next());
				Ref act = rc.getRef();
				assertEquals(exp.getName(), act.getName());
				assertEquals(exp.getObjectId(), act.getObjectId());
				assertEquals(0, rc.getRef().getUpdateIndex());
			}
			assertFalse(rc.next());
		}
	}

	private static ReftableReader read(byte[] table) {
		return new ReftableReader(BlockSource.from(table), true);
	}

	private static byte[] write(Ref... refs) throws IOException {
		return write(List.of(refs));
	}

	private static byte[] write(List<Ref> refs) throws IOException {
		ByteArrayOutputStream buffer = new ByteArrayOutputStream();
		new ReftableWriter(buffer).begin().sortAndWriteRefs(refs).finish();
		return buffer.toByteArray();
	}

	private static void replaceBytes(byte[] table, byte[] old,
			byte[] replacement) {
		assertEquals(old.length, replacement.length);
		for (int i = 0; i <= table.length - old.length; i++) {
			if (Arrays.equals(table, i, i + old.length, old, 0, old.length)) {
				System.arraycopy(replacement, 0, table, i, replacement.length);
				return;
			}
		}
		throw new AssertionError("Ref name not found in table");
	}

	private static Ref ref(String name, int value) {
		return new ObjectIdRef.PeeledNonTag(PACKED, name, id(value));
	}

	private static ObjectId id(int value) {
		return new ObjectId(Integer.reverseBytes(value), 0, 0, 0, 0);
	}
}
