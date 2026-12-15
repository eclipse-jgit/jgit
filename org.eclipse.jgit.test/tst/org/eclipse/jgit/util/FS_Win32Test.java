/*
 * Copyright (c) 2026 Vector Informatik GmbH and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.jgit.hooks.PreCommitHook;
import org.eclipse.jgit.junit.JGitTestUtil;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.util.ProcessResult.Status;
import org.junit.Test;

public class FS_Win32Test extends RepositoryTestCase {

	@Test
	public void testQuoteWindowsArgument() {
		assertEquals("\"\"", FS_Win32.quoteWindowsArgument(""));
		assertEquals("\"a b\"", FS_Win32.quoteWindowsArgument("a b"));
		assertEquals("\"a\\\"b\"", FS_Win32.quoteWindowsArgument("a\"b"));
		assertEquals("\"a\\\\\\\"b\"", FS_Win32.quoteWindowsArgument("a\\\"b"));
		assertEquals("\"C:\\a b\\c\"",
				FS_Win32.quoteWindowsArgument("C:\\a b\\c"));
		assertEquals("\"C:\\a\\\\\"", FS_Win32.quoteWindowsArgument("C:\\a\\"));
	}

	@Test
	public void testDiscoverHookShell() throws Exception {
		File root = createTempDirectory("git-for-windows");
		File cmdGit = touch(root, "cmd/git.exe");

		assertNull(FS_Win32.discoverHookShell(null, null));
		assertNull(FS_Win32.discoverHookShell(cmdGit, null));

		// Not the shell without the wrapper's PATH setup
		touch(root, "usr/bin/sh.exe");
		assertNull(FS_Win32.discoverHookShell(cmdGit, null));

		File binShell = touch(root, "bin/sh.exe");
		assertEquals(binShell, FS_Win32.discoverHookShell(cmdGit, null));

		// Only cmd\git.exe counts, not any other git of the installation
		assertNull(
				FS_Win32.discoverHookShell(touch(root, "bin/git.exe"), null));
		assertNull(FS_Win32
				.discoverHookShell(touch(root, "mingw64/bin/git.exe"), null));
	}

	@Test
	public void testDiscoverHookShellOnPath() throws Exception {
		File shims = createTempDirectory("shims");
		File git = touch(shims, "git.exe");
		assertNull(FS_Win32.discoverHookShell(git, shims.getPath()));

		File shell = touch(shims, "sh.exe");
		shell.setExecutable(true);
		assertEquals(shell, FS_Win32.discoverHookShell(git, shims.getPath()));
		assertEquals(shell, FS_Win32.discoverHookShell(null, shims.getPath()));
	}

	@Test
	public void testNoShellSearchWithoutHook() throws Exception {
		AtomicInteger searches = new AtomicInteger();
		FS fs = new FS_Win32() {

			@Override
			protected File discoverGitExe() {
				searches.incrementAndGet();
				return null;
			}
		};
		assertEquals(Status.NOT_PRESENT,
				fs.runHookIfPresent(db, PreCommitHook.NAME, new String[0], null,
						null, null).getStatus());
		assertEquals(0, searches.get());
	}

	@Test
	public void testHookNotSupportedWithoutShell() throws Exception {
		FS fs = new FS_Win32() {

			@Override
			protected File discoverGitExe() {
				return null;
			}
		};
		assertEquals(Status.NOT_PRESENT,
				fs.runHookIfPresent(db, PreCommitHook.NAME, new String[0], null,
						null, null).getStatus());

		File hook = new File(db.getDirectory(), "hooks/" + PreCommitHook.NAME);
		JGitTestUtil.write(hook, "#!/bin/sh\nexit 1");
		FS.DETECTED.setExecute(hook, true);
		assertEquals(Status.NOT_SUPPORTED,
				fs.runHookIfPresent(db, PreCommitHook.NAME, new String[0], null,
						null, null).getStatus());
	}

	private static File touch(File root, String path) throws IOException {
		File file = new File(root, path);
		JGitTestUtil.write(file, "");
		return file;
	}
}
