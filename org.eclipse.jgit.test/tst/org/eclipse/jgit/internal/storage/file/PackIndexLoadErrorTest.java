/*
 * Copyright (c) 2026 Qualcomm Technologies, Inc. and/or its subsidiaries and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.storage.file;

import static org.eclipse.jgit.internal.storage.pack.PackExt.BITMAP_INDEX;
import static org.eclipse.jgit.internal.storage.pack.PackExt.INDEX;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assume.assumeFalse;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jgit.errors.PackInvalidException;
import org.eclipse.jgit.errors.PackMismatchException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.Test;

public class PackIndexLoadErrorTest extends GcTestCase {
	private int packCount;

	@Test
	public void unreadableIndexDoesNotInvalidatePack() throws Exception {
		Pack pack = insertPack(10);
		File idx = pack.getPackFile().create(INDEX);
		idx.setReadable(false);
		try {
			assumeFalse("cannot make the index unreadable", idx.canRead());
			assertThrows(FileNotFoundException.class, () -> pack.getIndex());
		} finally {
			idx.setReadable(true);
		}

		assertNotNull(pack.getIndex());
	}

	@Test
	public void deletedIndexInvalidatesPack() throws Exception {
		Pack pack = insertPack(10);
		Files.delete(pack.getPackFile().create(INDEX).toPath());

		assertThrows(FileNotFoundException.class, () -> pack.getIndex());
		assertThrows(PackInvalidException.class, () -> pack.getIndex());
	}

	@Test
	public void truncatedIndexInvalidatesPack() throws Exception {
		Pack pack = insertPack(10);
		File idx = pack.getPackFile().create(INDEX);
		idx.setWritable(true);
		try (FileChannel c = FileChannel.open(idx.toPath(),
				StandardOpenOption.WRITE)) {
			c.truncate(100);
		}

		assertThrows(IOException.class, () -> pack.getIndex());
		assertThrows(PackInvalidException.class, () -> pack.getIndex());
	}

	@Test
	public void mismatchedIndexInvalidatesPack() throws Exception {
		Pack pack = insertPack(10);
		Pack other = insertPack(10);
		assertNotNull(pack.getIndex());
		pack.close();
		Files.copy(other.getPackFile().create(INDEX).toPath(),
				pack.getPackFile().create(INDEX).toPath(),
				StandardCopyOption.REPLACE_EXISTING);

		assertThrows(PackMismatchException.class, () -> pack.getIndex());
		assertThrows(PackInvalidException.class, () -> pack.getIndex());
	}

	@Test
	public void unreadableBitmapIsOpenedAgain() throws Exception {
		Pack pack = packWithBitmap();
		File bitmap = pack.getPackFile().create(BITMAP_INDEX);
		bitmap.setReadable(false);
		try {
			assumeFalse("cannot make the bitmap unreadable", bitmap.canRead());
			assertNull(pack.getBitmapIndex());
		} finally {
			bitmap.setReadable(true);
		}

		assertNotNull(pack.getBitmapIndex());
	}

	@Test
	public void unreadableIndexKeepsBitmap() throws Exception {
		Pack pack = packWithBitmap();
		File idx = pack.getPackFile().create(INDEX);
		idx.setReadable(false);
		try {
			assumeFalse("cannot make the index unreadable", idx.canRead());
			assertNull(pack.getBitmapIndex());
		} finally {
			idx.setReadable(true);
		}

		assertNotNull(pack.getBitmapIndex());
	}

	@Test
	public void deletedBitmapIsForgotten() throws Exception {
		Pack pack = packWithBitmap();
		Path bitmap = pack.getPackFile().create(BITMAP_INDEX).toPath();
		Path saved = bitmap.resolveSibling("saved");
		Files.move(bitmap, saved);
		assertNull(pack.getBitmapIndex());
		Files.move(saved, bitmap);

		assertNull(pack.getBitmapIndex());
	}

	/** Create a pack with a bitmap index, whose indexes are not loaded. */
	private Pack packWithBitmap() throws Exception {
		RevCommit tip = commitChain(10);
		tr.update("refs/heads/main", tip);
		gc.gc().get();
		Pack pack = singlePack();
		pack.close();
		return pack;
	}

	/** Insert blobs into a new pack, without loading any index of the pack. */
	private Pack insertPack(int blobs) throws Exception {
		int n = packCount++;
		Set<Pack> before = new HashSet<>(repo.getObjectDatabase().getPacks());
		try (PackInserter ins = repo.getObjectDatabase().newPackInserter()) {
			ins.checkExisting(false);
			for (int i = 0; i < blobs; i++) {
				ins.insert(Constants.OBJ_BLOB,
						Constants.encode("pack " + n + " blob " + i));
			}
			ins.flush();
		}
		List<Pack> added = new ArrayList<>(repo.getObjectDatabase().getPacks());
		added.removeAll(before);
		assertEquals(1, added.size());
		return added.get(0);
	}
}
