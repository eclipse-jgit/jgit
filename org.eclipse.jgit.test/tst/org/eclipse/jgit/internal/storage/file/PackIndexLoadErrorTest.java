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

import static org.eclipse.jgit.internal.storage.pack.PackExt.INDEX;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assume.assumeFalse;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import org.eclipse.jgit.errors.PackInvalidException;
import org.eclipse.jgit.errors.PackMismatchException;
import org.junit.Test;

public class PackIndexLoadErrorTest extends GcTestCase {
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
}
