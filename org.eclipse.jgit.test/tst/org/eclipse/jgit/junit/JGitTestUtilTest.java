/*
 * Copyright (C) 2026 and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.junit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;

import org.eclipse.jgit.lib.ObjectFormat;
import org.junit.Test;

public class JGitTestUtilTest {
	@Test
	public void fakeNameMatchesFormatLength() {
		for (ObjectFormat f : ObjectFormat.values()) {
			assertEquals(f.getStringLength(),
					JGitTestUtil.fakeName(f, "seed").length());
		}
	}

	@Test
	public void fakeNameDependsOnSeed() {
		assertEquals(JGitTestUtil.fakeName(ObjectFormat.SHA1, "a"),
				JGitTestUtil.fakeName(ObjectFormat.SHA1, "a"));
		assertNotEquals(JGitTestUtil.fakeName(ObjectFormat.SHA1, "a"),
				JGitTestUtil.fakeName(ObjectFormat.SHA1, "b"));
	}

	@Test
	public void fakeIdForSha1() {
		assertEquals(JGitTestUtil.fakeName(ObjectFormat.SHA1, "a"),
				JGitTestUtil.fakeId(ObjectFormat.SHA1, "a").name());
	}

	@Test
	public void fakeIdRejectsSha256() {
		// SHA-256: ObjectId is fixed at 20 bytes.
		assertThrows(IllegalArgumentException.class,
				() -> JGitTestUtil.fakeId(ObjectFormat.SHA256, "a"));
	}
}
