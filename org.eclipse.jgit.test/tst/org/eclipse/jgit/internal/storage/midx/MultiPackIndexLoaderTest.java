/*
 * Copyright (C) 2024, GerritForge Inc. and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.midx;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.jgit.internal.storage.file.PackIndex;
import org.eclipse.jgit.internal.storage.midx.MultiPackIndexLoader.MultiPackIndexFormatException;
import org.eclipse.jgit.junit.FakeIndexFactory;
import org.eclipse.jgit.junit.JGitTestUtil;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.util.NB;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Test that the loader accepts valid files, discard broken files
 * <p>
 * Contents and lookups are covered in the MultiPackIndexTest
 */
public class MultiPackIndexLoaderTest {

	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	@Test
	public void load_validFile_basic_upstream() throws Exception {
		MultiPackIndex midx = MultiPackIndexLoader
				.open(JGitTestUtil.getTestResourceFile("multi-pack-index.v1"));
		assertNotNull(midx);
	}

	@Test
	public void load_validFile_basic_jgit() throws Exception {
		PackIndex idxOne = FakeIndexFactory.indexOf(List.of(
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000001", 500),
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000005", 12),
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000010", 1500)));
		PackIndex idxTwo = FakeIndexFactory.indexOf(List.of(
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000002", 501),
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000003", 13),
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000015", 1501)));
		PackIndex idxThree = FakeIndexFactory.indexOf(List.of(
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000004", 502),
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000007", 14),
				new FakeIndexFactory.IndexObject(
						"0000000000000000000000000000000000000012", 1502)));

		PackIndexMerger data = PackIndexMerger.builder().addPack("p1", idxOne)
				.addPack("p2", idxTwo).addPack("p3", idxThree).build();
		MultiPackIndexWriter writer = new MultiPackIndexWriter();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		writer.write(NullProgressMonitor.INSTANCE, out, data);

		MultiPackIndex midx = MultiPackIndexLoader
				.read(new ByteArrayInputStream(out.toByteArray()));
		assertNotNull(midx);
	}

	@Test
	public void load_emptyFile() {
		assertThrows(IOException.class, () -> MultiPackIndexLoader
				.read(new ByteArrayInputStream(new byte[0])));
	}

	@Test
	public void load_rubbishFile() {
		assertThrows(MultiPackIndexLoader.MultiPackIndexFormatException.class,
				() -> MultiPackIndexLoader.read(new ByteArrayInputStream(
						"More than 12 bytes of not-midx".getBytes(UTF_8))));
	}

	@Test
	public void open_largeFileAndErrorCases() throws Exception {
		byte[] rawMidx = buildLargeMidxBytes(600);
		assertTrue(rawMidx.length > 16 * 1024);

		File midxFile = tmp.newFile("multi-pack-index");
		try (FileOutputStream out = new FileOutputStream(midxFile)) {
			out.write(rawMidx);
		}

		MultiPackIndex fromFile = MultiPackIndexLoader.open(midxFile);
		MultiPackIndex fromMem = MultiPackIndexLoader
				.read(new ByteArrayInputStream(rawMidx));
		assertEquals(600, fromFile.getObjectCount());
		assertArrayEquals(fromMem.getChecksum(), fromFile.getChecksum());
		assertEquals(fromMem.findPosition(ObjectId
				.fromString(String.format("%040x", Integer.valueOf(1)))),
				fromFile.findPosition(ObjectId.fromString(
						String.format("%040x", Integer.valueOf(1)))));
		assertEquals(fromMem.findPosition(ObjectId
				.fromString(String.format("%040x", Integer.valueOf(600)))),
				fromFile.findPosition(ObjectId.fromString(
						String.format("%040x", Integer.valueOf(600)))));

		assertThrows(FileNotFoundException.class, () -> MultiPackIndexLoader
				.open(new File(tmp.getRoot(), "missing-midx")));

		File truncatedFile = tmp.newFile("truncated-midx");
		try (FileOutputStream out = new FileOutputStream(truncatedFile)) {
			out.write(Arrays.copyOf(rawMidx, rawMidx.length - 10));
		}
		assertThrows(IOException.class,
				() -> MultiPackIndexLoader.open(truncatedFile));
	}

	@Test
	public void load_oidLookupBeforeFanout_matchesNormalOrder()
			throws Exception {
		List<FakeIndexFactory.IndexObject> p1 = new ArrayList<>();
		for (int b = 0; b < 256; b += 17) {
			p1.add(new FakeIndexFactory.IndexObject(
					String.format("%02x%038x", Integer.valueOf(b),
							Integer.valueOf(1)),
					12L + b * 32L));
		}
		PackIndexMerger data = PackIndexMerger.builder()
				.addPack("pack-1.idx", FakeIndexFactory.indexOf(p1)).build();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new MultiPackIndexWriter().write(NullProgressMonitor.INSTANCE, out,
				data);
		MultiPackIndex fromNormalOrder = MultiPackIndexLoader
				.read(new ByteArrayInputStream(out.toByteArray()));

		int n = fromNormalOrder.getObjectCount();
		byte[] fanout = new byte[256 * 4];
		byte[] flatOids = new byte[n * 20];
		byte[] offsets = new byte[n * 8];
		int[] counts = new int[256];
		for (int i = 0; i < n; i++) {
			ObjectId oid = fromNormalOrder.getObjectAt(i);
			oid.copyRawTo(flatOids, i * 20);
			counts[oid.getFirstByte()]++;
			NB.encodeInt32(offsets, i * 8, fromNormalOrder.getPackId(i));
			NB.encodeInt32(offsets, i * 8 + 4,
					(int) fromNormalOrder.getOffset(i));
		}
		int running = 0;
		for (int b = 0; b < 256; b++) {
			running += counts[b];
			NB.encodeInt32(fanout, b * 4, running);
		}
		byte[] packNames = "pack-1.idx\0".getBytes(UTF_8);

		// Place OIDL before OIDF to exercise deferred bucketing.
		byte[] reordered = syntheticMidx(1,
				new int[] { MultiPackIndexConstants.MIDX_CHUNKID_PACKNAMES,
						MultiPackIndexConstants.MIDX_CHUNKID_OIDLOOKUP,
						MultiPackIndexConstants.MIDX_CHUNKID_OIDFANOUT,
						MultiPackIndexConstants.MIDX_CHUNKID_OBJECTOFFSETS },
				new byte[][] { packNames, flatOids, fanout, offsets });

		MultiPackIndex fromReordered = MultiPackIndexLoader
				.read(new ByteArrayInputStream(reordered));
		assertEquals(n, fromReordered.getObjectCount());
		for (int i = 0; i < n; i++) {
			ObjectId oid = fromNormalOrder.getObjectAt(i);
			assertEquals(i, fromReordered.findPosition(oid));
			assertEquals(oid, fromReordered.getObjectAt(i));
			assertEquals(fromNormalOrder.getOffset(i),
					fromReordered.getOffset(i));
		}

		// Duplicate OIDL before OIDF must fail with midxChunkRepeated.
		byte[] duplicateOidl = syntheticMidx(1,
				new int[] { MultiPackIndexConstants.MIDX_CHUNKID_OIDLOOKUP,
						MultiPackIndexConstants.MIDX_CHUNKID_OIDLOOKUP,
						MultiPackIndexConstants.MIDX_CHUNKID_OIDFANOUT,
						MultiPackIndexConstants.MIDX_CHUNKID_PACKNAMES,
						MultiPackIndexConstants.MIDX_CHUNKID_OBJECTOFFSETS },
				new byte[][] { flatOids, flatOids, fanout, packNames,
						offsets });
		MultiPackIndexFormatException dupEx = assertThrows(
				MultiPackIndexFormatException.class, () -> MultiPackIndexLoader
						.read(new ByteArrayInputStream(duplicateOidl)));
		assertEquals("midx chunk id 0x4f49444c appears multiple times",
				dupEx.getMessage());
	}

	private static byte[] syntheticMidx(int packCount, int[] chunkIds,
			byte[][] chunks) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] hdr = new byte[12];
		NB.encodeInt32(hdr, 0, MultiPackIndexConstants.MIDX_SIGNATURE);
		hdr[4] = MultiPackIndexConstants.MIDX_VERSION;
		hdr[5] = MultiPackIndexConstants.OID_HASH_VERSION;
		hdr[6] = (byte) chunkIds.length;
		hdr[7] = 0;
		NB.encodeInt32(hdr, 8, packCount);
		out.write(hdr);

		long offset = 12L
				+ (long) (chunkIds.length + 1)
						* MultiPackIndexConstants.CHUNK_LOOKUP_WIDTH;
		byte[] entry = new byte[MultiPackIndexConstants.CHUNK_LOOKUP_WIDTH];
		for (int i = 0; i < chunkIds.length; i++) {
			NB.encodeInt32(entry, 0, chunkIds[i]);
			NB.encodeInt64(entry, 4, offset);
			out.write(entry);
			offset += chunks[i].length;
		}
		NB.encodeInt32(entry, 0, 0);
		NB.encodeInt64(entry, 4, offset);
		out.write(entry);

		for (byte[] chunk : chunks) {
			out.write(chunk);
		}
		out.write(new byte[20]); // checksum trailer
		return out.toByteArray();
	}

	@Test
	public void load_oidLookupLengthMismatch_throws() throws Exception {
		byte[] fanout = new byte[256 * 4];
		for (int b = 0; b < 256; b++) {
			NB.encodeInt32(fanout, b * 4, 2);
		}
		// 2 objects require 40 bytes in OIDL, declare 20 bytes instead.
		byte[] raw = syntheticMidxWithFanoutAndOidLookupLen(fanout, 20L);
		assertThrows(MultiPackIndexFormatException.class,
				() -> MultiPackIndexLoader.read(new ByteArrayInputStream(raw)));
	}

	@Test
	public void load_nonMonotonicFanout_throws() throws Exception {
		byte[] fanout = new byte[256 * 4];
		NB.encodeInt32(fanout, 0, 5);
		for (int b = 1; b < 256; b++) {
			NB.encodeInt32(fanout, b * 4, 3);
		}
		byte[] raw = syntheticMidxWithFanoutAndOidLookupLen(fanout, 60L);
		assertThrows(MultiPackIndexFormatException.class,
				() -> MultiPackIndexLoader.read(new ByteArrayInputStream(raw)));
	}

	@Test
	public void load_oidLookupOver2GiB_enforcesPerBucketLimit()
			throws Exception {
		// Declare 110M objects (2.2 GiB > Integer.MAX_VALUE - 8): 1 object in
		// bucket 0 and 109,999,999 objects in bucket 1. The loader should enter
		// per-bucket reading rather than failing on total chunk length, read
		// bucket 0's 20 bytes, and then reject oversized bucket 1 before
		// attempting to allocate a >2 GiB array.
		int overLimitObjects = 110_000_000;
		byte[] fanout = new byte[256 * 4];
		NB.encodeInt32(fanout, 0, 1);
		for (int b = 1; b < 256; b++) {
			NB.encodeInt32(fanout, b * 4, overLimitObjects);
		}
		byte[] prefix = syntheticMidxWithFanoutAndOidLookupLen(fanout,
				overLimitObjects * 20L);
		byte[] raw = Arrays.copyOf(prefix, prefix.length + 20);
		ByteArrayInputStream in = new ByteArrayInputStream(raw);
		assertThrows(MultiPackIndexFormatException.class,
				() -> MultiPackIndexLoader.read(in));
		// Bucket 0 (20 bytes) was consumed before bucket 1 failed the limit.
		assertEquals(0, in.available());
	}

	private static byte[] syntheticMidxWithFanoutAndOidLookupLen(byte[] fanout,
			long oidLookupLen) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] hdr = new byte[12];
		NB.encodeInt32(hdr, 0, MultiPackIndexConstants.MIDX_SIGNATURE);
		hdr[4] = MultiPackIndexConstants.MIDX_VERSION;
		hdr[5] = MultiPackIndexConstants.OID_HASH_VERSION;
		hdr[6] = 2; // OIDF + OIDL
		hdr[7] = 0;
		NB.encodeInt32(hdr, 8, 1);
		out.write(hdr);

		long oidfOffset = 12L + 3L * MultiPackIndexConstants.CHUNK_LOOKUP_WIDTH;
		long oidlOffset = oidfOffset + fanout.length;
		long endOffset = oidlOffset + oidLookupLen;

		byte[] entry = new byte[MultiPackIndexConstants.CHUNK_LOOKUP_WIDTH];
		NB.encodeInt32(entry, 0, MultiPackIndexConstants.MIDX_CHUNKID_OIDFANOUT);
		NB.encodeInt64(entry, 4, oidfOffset);
		out.write(entry);

		NB.encodeInt32(entry, 0, MultiPackIndexConstants.MIDX_CHUNKID_OIDLOOKUP);
		NB.encodeInt64(entry, 4, oidlOffset);
		out.write(entry);

		NB.encodeInt32(entry, 0, 0);
		NB.encodeInt64(entry, 4, endOffset);
		out.write(entry);

		out.write(fanout);
		return out.toByteArray();
	}

	private static byte[] buildLargeMidxBytes(int totalObjects)
			throws IOException {
		List<FakeIndexFactory.IndexObject> p1 = new ArrayList<>();
		List<FakeIndexFactory.IndexObject> p2 = new ArrayList<>();
		for (int i = 1; i <= totalObjects; i++) {
			FakeIndexFactory.IndexObject obj = new FakeIndexFactory.IndexObject(
					String.format("%040x", Integer.valueOf(i)), 12L + i * 32L);
			if ((i & 1) == 0) {
				p1.add(obj);
			} else {
				p2.add(obj);
			}
		}
		PackIndexMerger data = PackIndexMerger.builder()
				.addPack("pack-1.idx", FakeIndexFactory.indexOf(p1))
				.addPack("pack-2.idx", FakeIndexFactory.indexOf(p2)).build();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new MultiPackIndexWriter().write(NullProgressMonitor.INSTANCE, out,
				data);
		return out.toByteArray();
	}
}
