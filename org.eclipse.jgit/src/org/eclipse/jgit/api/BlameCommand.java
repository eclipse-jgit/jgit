/*
 * Copyright (C) 2011, 2019 GitHub Inc. and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.api;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.InvalidConfigurationException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.blame.BlameGenerator;
import org.eclipse.jgit.blame.BlameResult;
import org.eclipse.jgit.diff.DiffAlgorithm;
import org.eclipse.jgit.diff.RawTextComparator;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.Config;
import org.eclipse.jgit.lib.ConfigConstants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.util.FS;
import org.eclipse.jgit.util.IO;
import org.eclipse.jgit.util.RawCharUtil;
import org.eclipse.jgit.util.RawParseUtils;

/**
 * Blame command for building a {@link org.eclipse.jgit.blame.BlameResult} for a
 * file path.
 * <p>
 * Commits listed in the file {@code .git-blame-ignore-revs} at the top of the
 * working tree, if it is a regular file and not a symbolic link, and in the
 * files named by the {@code blame.ignoreRevsFile} configuration are ignored,
 * see {@link #setIgnoreRevs(Collection)}. The files contain one full commit id
 * per line; blank lines and text after {@code #} are skipped. An empty
 * configuration value clears the list of files, including the default one.
 * Relative paths are resolved against the top of the working tree and skipped
 * in a bare repository; {@code ~/} and the {@code :(optional)} prefix are
 * supported. Use {@link #setUseIgnoreRevsFile(boolean)} to blame without
 * reading these files.
 */
public class BlameCommand extends GitCommand<BlameResult> {

	private static final String DEFAULT_IGNORE_REVS_FILE = ".git-blame-ignore-revs"; //$NON-NLS-1$

	private static final String OPTIONAL_PREFIX = ":(optional)"; //$NON-NLS-1$

	private String path;

	private DiffAlgorithm diffAlgorithm;

	private RawTextComparator textComparator;

	private ObjectId startCommit;

	private Collection<ObjectId> reverseEndCommits;

	private Boolean followFileRenames;

	/**
	 * Constructor for BlameCommand
	 *
	 * @param repo
	 *            the {@link org.eclipse.jgit.lib.Repository}
	 */
	public BlameCommand(Repository repo) {
		super(repo);
	}

	/**
	 * Set file path.
	 *
	 * @param filePath
	 *            file path (with <code>/</code> as separator)
	 * @return this command
	 */
	public BlameCommand setFilePath(String filePath) {
		this.path = filePath;
		return this;
	}

	/**
	 * Set diff algorithm
	 *
	 * @param diffAlgorithm
	 *            a {@link org.eclipse.jgit.diff.DiffAlgorithm} object.
	 * @return this command
	 */
	public BlameCommand setDiffAlgorithm(DiffAlgorithm diffAlgorithm) {
		this.diffAlgorithm = diffAlgorithm;
		return this;
	}

	/**
	 * Set raw text comparator
	 *
	 * @param textComparator
	 *            a {@link org.eclipse.jgit.diff.RawTextComparator}
	 * @return this command
	 */
	public BlameCommand setTextComparator(RawTextComparator textComparator) {
		this.textComparator = textComparator;
		return this;
	}

	/**
	 * Set start commit id
	 *
	 * @param commit
	 *            id of a commit
	 * @return this command
	 */
	public BlameCommand setStartCommit(AnyObjectId commit) {
		this.startCommit = commit.toObjectId();
		return this;
	}

	/**
	 * Enable (or disable) following file renames.
	 * <p>
	 * If true renames are followed using the standard FollowFilter behavior
	 * used by RevWalk (which matches {@code git log --follow} in the C
	 * implementation). This is not the same as copy/move detection as
	 * implemented by the C implementation's of {@code git blame -M -C}.
	 *
	 * @param follow
	 *            enable following.
	 * @return {@code this}
	 */
	public BlameCommand setFollowFileRenames(boolean follow) {
		followFileRenames = Boolean.valueOf(follow);
		return this;
	}

	/**
	 * Configure the command to compute reverse blame (history of deletes).
	 *
	 * @param start
	 *            oldest commit to traverse from. The result file will be loaded
	 *            from this commit's tree.
	 * @param end
	 *            most recent commit to stop traversal at. Usually an active
	 *            branch tip, tag, or HEAD.
	 * @return {@code this}
	 * @throws java.io.IOException
	 *             the repository cannot be read.
	 */
	public BlameCommand reverse(AnyObjectId start, AnyObjectId end)
			throws IOException {
		return reverse(start, Collections.singleton(end.toObjectId()));
	}

	/**
	 * Configure the generator to compute reverse blame (history of deletes).
	 *
	 * @param start
	 *            oldest commit to traverse from. The result file will be loaded
	 *            from this commit's tree.
	 * @param end
	 *            most recent commits to stop traversal at. Usually an active
	 *            branch tip, tag, or HEAD.
	 * @return {@code this}
	 * @throws java.io.IOException
	 *             the repository cannot be read.
	 */
	public BlameCommand reverse(AnyObjectId start, Collection<ObjectId> end)
			throws IOException {
		startCommit = start.toObjectId();
		reverseEndCommits = new ArrayList<>(end);
		return this;
	}

	private Collection<? extends ObjectId> ignoreRevs;

	private boolean useIgnoreRevsFile = true;

	/**
	 * Set revisions to ignore during blame.
	 * <p>
	 * These are ignored in addition to the commits listed in
	 * {@code .git-blame-ignore-revs} and in the files named by the
	 * {@code blame.ignoreRevsFile} configuration. Ignored revisions have no
	 * effect on a reverse blame.
	 *
	 * @param revs
	 *            collection of commit {@link org.eclipse.jgit.lib.ObjectId}s to
	 *            ignore.
	 * @return this command
	 * @since 7.8
	 */
	public BlameCommand setIgnoreRevs(Collection<? extends ObjectId> revs) {
		this.ignoreRevs = revs;
		return this;
	}

	/**
	 * Set whether to ignore the commits listed in
	 * {@code .git-blame-ignore-revs} and in the files named by the
	 * {@code blame.ignoreRevsFile} configuration. Commits passed to
	 * {@link #setIgnoreRevs(Collection)} are ignored in any case.
	 *
	 * @param use
	 *            {@code true} (the default) to read the files, {@code false} to
	 *            not read them, like {@code git blame --no-ignore-revs-file}
	 * @return this command
	 * @since 8.1
	 */
	public BlameCommand setUseIgnoreRevsFile(boolean use) {
		this.useIgnoreRevsFile = use;
		return this;
	}

	/**
	 * {@inheritDoc}
	 * <p>
	 * Generate a list of lines with information about when the lines were
	 * introduced into the file path.
	 *
	 * @throws InvalidConfigurationException
	 *             if {@code blame.ignoreRevsFile} has no value or names a file
	 *             that cannot be read, or if a file contains a line that is not
	 *             a full object id
	 */
	@Override
	public BlameResult call() throws GitAPIException {
		checkCallable();
		Set<ObjectId> ignored = new HashSet<>();
		if (useIgnoreRevsFile) {
			readIgnoreRevsFiles(ignored);
		}
		if (ignoreRevs != null) {
			ignored.addAll(ignoreRevs);
		}
		try (BlameGenerator gen = new BlameGenerator(repo, path)) {
			if (diffAlgorithm != null)
				gen.setDiffAlgorithm(diffAlgorithm);
			if (textComparator != null)
				gen.setTextComparator(textComparator);
			if (followFileRenames != null)
				gen.setFollowFileRenames(followFileRenames.booleanValue());
			gen.setIgnoreRevs(ignored);

			if (reverseEndCommits != null)
				gen.reverse(startCommit, reverseEndCommits);
			else if (startCommit != null)
				gen.push(null, startCommit);
			else {
				gen.prepareHead();
			}
			return gen.computeBlameResult();
		} catch (IOException e) {
			throw new JGitInternalException(e.getMessage(), e);
		}
	}

	private void readIgnoreRevsFiles(Set<ObjectId> ids)
			throws InvalidConfigurationException {
		FS fs = repo.getFS();
		if (fs == null) {
			// A repository that isn't local has no files to read.
			return;
		}
		// Absolute, since relative paths are skipped below.
		File workTree = repo.isBare() ? null
				: repo.getWorkTree().getAbsoluteFile();
		List<File> files = new ArrayList<>();
		if (workTree != null) {
			File file = new File(workTree, DEFAULT_IGNORE_REVS_FILE);
			if (fs.isFile(file) && Files.isReadable(file.toPath())) {
				files.add(file);
			}
		}
		for (String name : repo.getConfig().getStringList(
				ConfigConstants.CONFIG_BLAME_SECTION, null,
				ConfigConstants.CONFIG_KEY_IGNORE_REVS_FILE)) {
			if (Config.isMissing(name)) {
				throw new InvalidConfigurationException(MessageFormat.format(
						JGitText.get().missingConfigurationForKey,
						"blame.ignoreRevsFile")); //$NON-NLS-1$
			}
			// A parsed "ignoreRevsFile =" is null.
			if (name == null || name.isEmpty()) {
				files.clear();
				continue;
			}
			boolean optional = name.startsWith(OPTIONAL_PREFIX);
			if (optional) {
				name = name.substring(OPTIONAL_PREFIX.length());
				if (name.isEmpty()) {
					continue;
				}
			}
			File file = name.startsWith("~/") //$NON-NLS-1$
					? fs.resolve(fs.userHome(), name.substring(2))
					: fs.resolve(workTree, name);
			// Without a working tree a relative path has no base.
			if (file.isAbsolute() && (!optional || file.exists())) {
				files.add(file);
			}
		}
		for (File file : files) {
			readIgnoreRevs(file, ids);
		}
	}

	private static void readIgnoreRevs(File file, Set<ObjectId> ids)
			throws InvalidConfigurationException {
		byte[] raw;
		try {
			raw = IO.readFully(file);
		} catch (IOException e) {
			throw new InvalidConfigurationException(MessageFormat
					.format(JGitText.get().cannotReadIgnoreRevsFile, file), e);
		}
		int line = 0;
		for (int ptr = 0; ptr < raw.length; ptr = RawParseUtils.nextLF(raw,
				ptr)) {
			line++;
			// Stops after a '#' or the end of the line
			int end = RawParseUtils.nextLF(raw, ptr, '#');
			if (raw[end - 1] == '#') {
				end--;
			}
			int start = RawCharUtil.trimLeadingWhitespace(raw, ptr, end);
			end = RawCharUtil.trimTrailingWhitespace(raw, start, end);
			if (start == end) {
				continue;
			}
			String id = RawParseUtils.decode(raw, start, end);
			try {
				ids.add(ObjectId.fromString(id));
			} catch (IllegalArgumentException e) {
				throw new InvalidConfigurationException(
						MessageFormat.format(JGitText.get().badIgnoreRevsLine,
								file, Integer.toString(line), id),
						e);
			}
		}
	}
}
