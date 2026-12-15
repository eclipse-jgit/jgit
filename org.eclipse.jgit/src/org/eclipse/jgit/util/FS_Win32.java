/*
 * Copyright (C) 2009, Google Inc.
 * Copyright (C) 2008, Shawn O. Pearce <spearce@spearce.org> and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.util;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.errors.CommandFailedException;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.treewalk.FileTreeIterator.FileEntry;
import org.eclipse.jgit.treewalk.FileTreeIterator.FileModeStrategy;
import org.eclipse.jgit.treewalk.WorkingTreeIterator.Entry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * FS implementation for Windows
 *
 * @since 3.0
 */
public class FS_Win32 extends FS {
	private static final Logger LOG = LoggerFactory.getLogger(FS_Win32.class);

	/**
	 * Shell used to run hooks, relative to a Git for Windows installation. It
	 * is a wrapper that, unlike {@code usr/bin/sh.exe}, puts git and the Unix
	 * tools hooks use on the PATH.
	 */
	private static final String GIT_FOR_WINDOWS_SHELL = "bin/sh.exe"; //$NON-NLS-1$

	/**
	 * Directory of a Git for Windows installation that its installer puts on
	 * the PATH, with the git executable JGit discovers.
	 */
	private static final String GIT_FOR_WINDOWS_CMD_DIR = "cmd"; //$NON-NLS-1$

	private volatile HookShell hookShell;

	/**
	 * Constructor
	 */
	public FS_Win32() {
		super();
	}

	/**
	 * Constructor
	 *
	 * @param src
	 *            instance whose attributes to copy
	 */
	protected FS_Win32(FS src) {
		super(src);
		if (src instanceof FS_Win32 win32) {
			hookShell = win32.hookShell;
		}
	}

	@Override
	public FS newInstance() {
		return new FS_Win32(this);
	}

	@Override
	public boolean supportsExecute() {
		return false;
	}

	@Override
	public boolean canExecute(File f) {
		return false;
	}

	@Override
	public boolean setExecute(File f, boolean canExec) {
		return false;
	}

	@Override
	public boolean isCaseSensitive() {
		return false;
	}

	@Override
	public boolean retryFailedLockFileCommit() {
		return true;
	}

	@Override
	public Entry[] list(File directory, FileModeStrategy fileModeStrategy) {
		if (!Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS)) {
			return NO_ENTRIES;
		}
		List<Entry> result = new ArrayList<>();
		FS fs = this;
		boolean checkExecutable = fs.supportsExecute();
		try {
			Files.walkFileTree(directory.toPath(),
					EnumSet.noneOf(FileVisitOption.class), 1,
					new SimpleFileVisitor<Path>() {
						@Override
						public FileVisitResult visitFile(Path file,
								BasicFileAttributes attrs) throws IOException {
							File f = file.toFile();
							FS.Attributes attributes = new FS.Attributes(fs, f,
									true, attrs.isDirectory(),
									checkExecutable && f.canExecute(),
									attrs.isSymbolicLink(),
									attrs.isRegularFile(),
									attrs.creationTime().toMillis(),
									attrs.lastModifiedTime().toInstant(),
									attrs.size());
							result.add(new FileEntry(f, fs, attributes,
									fileModeStrategy));
							return FileVisitResult.CONTINUE;
						}

						@Override
						public FileVisitResult visitFileFailed(Path file,
								IOException exc) throws IOException {
							// Just ignore it
							return FileVisitResult.CONTINUE;
						}
					});
		} catch (IOException e) {
			// Ignore
		}
		if (result.isEmpty()) {
			return NO_ENTRIES;
		}
		return result.toArray(new Entry[0]);
	}

	@Override
	protected File discoverGitExe() {
		String path = SystemReader.getInstance().getenv("PATH"); //$NON-NLS-1$
		File gitExe = searchPath(path, "git.exe", "git.cmd"); //$NON-NLS-1$ //$NON-NLS-2$

		if (gitExe == null) {
			if (searchPath(path, "bash.exe") != null) { //$NON-NLS-1$
				// This isn't likely to work, but its worth trying:
				// If bash is in $PATH, git should also be in $PATH.
				String w;
				try {
					w = readPipe(userHome(),
							new String[] { "bash", "--login", "-c", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
									"which git" }, // //$NON-NLS-1$
							SystemReader.getInstance().getDefaultCharset()
									.name());
				} catch (CommandFailedException e) {
					LOG.warn(e.getMessage());
					return null;
				}
				if (!StringUtils.isEmptyOrNull(w)) {
					// The path may be in cygwin/msys notation so resolve it right away
					gitExe = resolve(null, w);
				}
			}
		}

		return gitExe;
	}

	@Override
	protected File userHomeImpl() {
		String home = SystemReader.getInstance().getenv("HOME"); //$NON-NLS-1$
		if (home != null) {
			return resolve(null, home);
		}
		String homeDrive = SystemReader.getInstance().getenv("HOMEDRIVE"); //$NON-NLS-1$
		if (homeDrive != null) {
			String homePath = SystemReader.getInstance().getenv("HOMEPATH"); //$NON-NLS-1$
			if (homePath != null) {
				return new File(homeDrive, homePath);
			}
		}

		String homeShare = SystemReader.getInstance().getenv("HOMESHARE"); //$NON-NLS-1$
		if (homeShare != null) {
			return new File(homeShare);
		}

		return super.userHomeImpl();
	}

	@Override
	public ProcessBuilder runInShell(String cmd, String[] args) {
		List<String> argv = new ArrayList<>(3 + args.length);
		argv.add("cmd.exe"); //$NON-NLS-1$
		argv.add("/c"); //$NON-NLS-1$
		argv.add(cmd);
		argv.addAll(Arrays.asList(args));
		ProcessBuilder proc = new ProcessBuilder();
		proc.command(argv);
		return proc;
	}

	@Override
	public Attributes getAttributes(File path) {
		return FileUtils.getFileAttributesBasic(this, path);
	}

	/**
	 * Runs the hook with the shell of the Git for Windows installation that
	 * provides the discovered git executable, the same shell native Git uses
	 * for hooks. Without such a shell, hooks are not supported. The shell is
	 * only looked for once a hook was found.
	 */
	@Override
	public ProcessResult runHookIfPresent(Repository repository,
			String hookName, String[] args, OutputStream outRedirect,
			OutputStream errRedirect, String stdinArgs)
			throws JGitInternalException {
		return internalRunHookIfPresent(repository, hookName, args, outRedirect,
				errRedirect, stdinArgs);
	}

	@Override
	ProcessBuilder createHookProcess(File hookFile, String[] args) {
		File shell = getHookShell();
		if (shell == null) {
			return null;
		}
		// Let the shell exec the hook, so that it honors the hook's shebang
		String hook = QuotedString.BOURNE
				.quote(hookFile.getAbsolutePath().replace('\\', '/'));
		List<String> argv = new ArrayList<>(4 + args.length);
		argv.add(shell.getAbsolutePath());
		argv.add("-c"); //$NON-NLS-1$
		argv.add(hook + " \"$@\""); //$NON-NLS-1$
		argv.add(hook);
		argv.addAll(Arrays.asList(args));
		// A Windows process gets one command line, which it splits again by
		// the MSVCRT rules. Java only wraps arguments with blanks in double
		// quotes and doesn't escape double quotes inside them, which would
		// mangle the script and the hook's arguments. Quote them ourselves.
		for (int i = 1; i < argv.size(); i++) {
			argv.set(i, quoteWindowsArgument(argv.get(i)));
		}
		ProcessBuilder proc = new ProcessBuilder();
		proc.command(argv);
		return proc;
	}

	/**
	 * Get the shell used to run hooks.
	 * <p>
	 * The shell is searched once and remembered, also if none was found.
	 * Changing the PATH triggers a new search.
	 * </p>
	 *
	 * @return the shell, or {@code null} if there is none
	 */
	File getHookShell() {
		String path = SystemReader.getInstance().getenv("PATH"); //$NON-NLS-1$
		HookShell cached = hookShell;
		if (cached == null || !Objects.equals(cached.path(), path)) {
			File shell = discoverHookShell(discoverGitExe(), path);
			if (shell == null) {
				LOG.warn(JGitText.get().hooksNotRunNoShell);
			}
			cached = new HookShell(path, shell);
			hookShell = cached;
		}
		return cached.shell();
	}

	/**
	 * Find the shell to run hooks with: the one of the Git for Windows
	 * installation if the git executable is its {@code cmd\git.exe}, or else
	 * any {@code sh.exe} on the PATH (e.g. when Git for Windows' {@code bin} is
	 * on the PATH, or git is a package manager's shim).
	 *
	 * @param gitExe
	 *            the git executable, may be {@code null}
	 * @param path
	 *            the PATH to search for {@code sh.exe}, may be {@code null}
	 * @return the shell, or {@code null} if none was found
	 */
	static File discoverHookShell(File gitExe, String path) {
		File cmdDir = gitExe == null ? null
				: gitExe.getAbsoluteFile().getParentFile();
		if (cmdDir != null
				&& GIT_FOR_WINDOWS_CMD_DIR.equalsIgnoreCase(cmdDir.getName())
				&& cmdDir.getParentFile() != null) {
			File shell = new File(cmdDir.getParentFile(),
					GIT_FOR_WINDOWS_SHELL);
			if (shell.isFile()) {
				return shell;
			}
		}
		return searchPath(path, "sh.exe"); //$NON-NLS-1$
	}

	/**
	 * The shell found for a PATH.
	 *
	 * @param path
	 *            the PATH searched
	 * @param shell
	 *            the shell found, or {@code null}
	 */
	private record HookShell(String path, File shell) {
		// Value only
	}

	/**
	 * Quote an argument for the Windows command line, following the rules of
	 * the Microsoft C runtime that the Git for Windows shell parses its command
	 * line with.
	 *
	 * @param arg
	 *            the argument
	 * @return the argument, enclosed in double quotes and escaped
	 */
	static String quoteWindowsArgument(String arg) {
		StringBuilder quoted = new StringBuilder(arg.length() + 2);
		quoted.append('"');
		int backslashes = 0;
		for (int i = 0; i < arg.length(); i++) {
			char c = arg.charAt(i);
			if (c == '\\') {
				backslashes++;
				continue;
			}
			// Backslashes are only special in front of a double quote
			int escapes = c == '"' ? 2 * backslashes + 1 : backslashes;
			quoted.append("\\".repeat(escapes)); //$NON-NLS-1$
			quoted.append(c);
			backslashes = 0;
		}
		quoted.append("\\".repeat(2 * backslashes)); //$NON-NLS-1$
		quoted.append('"');
		return quoted.toString();
	}
}
