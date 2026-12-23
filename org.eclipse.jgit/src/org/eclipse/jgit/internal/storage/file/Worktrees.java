/*
 * Copyright (C) 2026, vogella GmbH and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.storage.file;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.text.MessageFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.util.IO;
import org.eclipse.jgit.util.RawParseUtils;

/**
 * Reads the administrative files Git keeps for the worktrees of a repository.
 */
public final class Worktrees {
	/**
	 * Directory in the common git directory that holds the git directories of
	 * linked worktrees.
	 */
	public static final String WORKTREES = "worktrees"; //$NON-NLS-1$

	private Worktrees() {
	}

	/**
	 * Get the git directories of all worktrees sharing a common directory.
	 *
	 * @param commonDir
	 *            the common git directory of the repository
	 * @return the common directory (the main worktree) followed by the git
	 *         directories of the linked worktrees, sorted by name
	 * @throws IOException
	 *             if the worktrees directory cannot be listed
	 */
	public static List<File> gitDirs(File commonDir) throws IOException {
		List<File> linked = linkedGitDirs(commonDir);
		List<File> all = new ArrayList<>(linked.size() + 1);
		all.add(commonDir);
		all.addAll(linked);
		return all;
	}

	/**
	 * Get the git directories of the linked worktrees of a repository.
	 * <p>
	 * Every directory below {@code worktrees} with a {@code HEAD} file counts,
	 * also when its worktree has been deleted, since its HEAD and index may
	 * still reference objects.
	 *
	 * @param commonDir
	 *            the common git directory of the repository
	 * @return the git directories of the linked worktrees, sorted by name
	 * @throws IOException
	 *             if the worktrees directory cannot be listed
	 */
	public static List<File> linkedGitDirs(File commonDir) throws IOException {
		File worktrees = new File(commonDir, WORKTREES);
		File[] dirs = worktrees.listFiles(
				d -> d.isDirectory() && new File(d, Constants.HEAD).isFile());
		if (dirs == null) {
			// Skipping worktrees we cannot list would let GC delete their objects.
			if (worktrees.exists()) {
				throw new IOException(MessageFormat.format(
						JGitText.get().cannotListWorktrees, worktrees));
			}
			return Collections.emptyList();
		}
		Arrays.sort(dirs);
		return Arrays.asList(dirs);
	}

	/**
	 * Read the location of the {@code .git} file of a linked worktree from its
	 * {@code gitdir} file.
	 *
	 * @param gitDir
	 *            git directory of the linked worktree
	 * @return the {@code .git} file in the worktree, or {@code null} if the
	 *         {@code gitdir} file is missing or empty
	 * @throws IOException
	 *             if the {@code gitdir} file cannot be read
	 */
	@Nullable
	public static File readGitdirFile(File gitDir) throws IOException {
		File gitdirFile = new File(gitDir, Constants.GITDIR_FILE);
		if (!gitdirFile.isFile()) {
			return null;
		}
		String path = RawParseUtils.decode(IO.readFully(gitdirFile)).trim();
		if (path.isEmpty()) {
			return null;
		}
		File dotGit = new File(path);
		// Git writes a path relative to the git directory with
		// worktree.useRelativePaths.
		return dotGit.isAbsolute() ? dotGit
				: new File(gitDir, path).getCanonicalFile();
	}

	/**
	 * Read the HEAD file of a worktree.
	 *
	 * @param gitDir
	 *            git directory of the worktree
	 * @return the trimmed content of the HEAD file, either {@code ref: <name>}
	 *         or an object id, or {@code null} if there is no HEAD file
	 * @throws IOException
	 *             if the HEAD file cannot be read
	 */
	@Nullable
	public static String readHead(File gitDir) throws IOException {
		File headFile = new File(gitDir, Constants.HEAD);
		if (!headFile.isFile()) {
			return null;
		}
		return RawParseUtils.decode(IO.readFully(headFile)).trim();
	}
}
