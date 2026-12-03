/*
 * Copyright (C) 2023, Thomas Wolf <twolf@apache.org> and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.dircache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.text.MessageFormat;
import java.util.Objects;

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.dircache.DirCacheCheckout.CheckoutMetadata;
import org.eclipse.jgit.dircache.DirCacheCheckout.StreamSupplier;
import org.eclipse.jgit.errors.CorruptObjectException;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.internal.util.CheckoutLimiter;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.FileModeCache;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.CoreConfig.EolStreamType;
import org.eclipse.jgit.lib.CoreConfig.SymLinks;
import org.eclipse.jgit.lib.FileModeCache.CacheItem;
import org.eclipse.jgit.treewalk.WorkingTreeOptions;
import org.eclipse.jgit.util.FS;
import org.eclipse.jgit.util.FileUtils;
import org.eclipse.jgit.util.RawParseUtils;
import org.eclipse.jgit.util.SystemReader;

/**
 * An object that can be used to check out many files.
 *
 * @since 6.6.1
 */
public class Checkout {

	private final FileModeCache cache;

	private final WorkingTreeOptions options;

	@NonNull
	private final CheckoutLimiter limiter;

	private boolean recursiveDelete;

	/**
	 * Creates a new {@link Checkout} for checking out from the given
	 * repository.
	 *
	 * @param repo
	 *            the {@link Repository} to check out from
	 */
	public Checkout(@NonNull Repository repo) {
		this(repo, null);
	}

	/**
	 * Creates a new {@link Checkout} for checking out from the given
	 * repository.
	 *
	 * @param repo
	 *            the {@link Repository} to check out from
	 * @param options
	 *            the {@link WorkingTreeOptions} to use; if {@code null},
	 *            read from the {@code repo} config when this object is
	 *            created
	 */
	public Checkout(@NonNull Repository repo, WorkingTreeOptions options) {
		this(repo, options, repo.getCheckoutLimits());
	}

	/**
	 * Creates a new {@link Checkout} for checking out from the given
	 * repository with explicit write limits.
	 *
	 * @param repo
	 *            the {@link Repository} to check out from
	 * @param options
	 *            the {@link WorkingTreeOptions} to use; if {@code null}, read
	 *            from the {@code repo} config when this object is created
	 * @param limits
	 *            explicit per-operation checkout limits
	 * @since 8.1
	 */
	public Checkout(@NonNull Repository repo,
			@Nullable WorkingTreeOptions options,
			@NonNull CheckoutLimits limits) {
		this.cache = new FileModeCache(repo);
		this.options = options != null ? options
				: repo.getConfig().get(WorkingTreeOptions.KEY);
		this.limiter = CheckoutLimiter.create(Objects.requireNonNull(limits));
	}

	/**
	 * Retrieves the {@link WorkingTreeOptions} of the repository that are
	 * used.
	 *
	 * @return the {@link WorkingTreeOptions}
	 */
	public WorkingTreeOptions getWorkingTreeOptions() {
		return options;
	}

	/**
	 * Defines whether directories that are in the way of the file to be checked
	 * out shall be deleted recursively.
	 *
	 * @param recursive
	 *            whether to delete such directories recursively
	 * @return {@code this}
	 */
	public Checkout setRecursiveDeletion(boolean recursive) {
		this.recursiveDelete = recursive;
		return this;
	}

	/**
	 * Ensure that the given parent directory exists, and cache the information
	 * that gitPath refers to a file.
	 *
	 * @param gitPath
	 *            of the file to be written
	 * @param parentDir
	 *            directory in which the file shall be placed, assumed to be the
	 *            parent of the {@code gitPath}
	 * @param makeSpace
	 *            whether to delete a possibly existing file at
	 *            {@code parentDir}
	 * @throws IOException
	 *             if the directory cannot be created, if necessary
	 */
	public void safeCreateParentDirectory(String gitPath, File parentDir,
			boolean makeSpace) throws IOException {
		cache.safeCreateParentDirectory(gitPath, parentDir, makeSpace);
	}

	/**
	 * Checks out the gitlink given by the {@link DirCacheEntry}.
	 *
	 * @param entry
	 *            {@link DirCacheEntry} to check out
	 * @param gitPath
	 *            the git path of the entry, if known already; otherwise
	 *            {@code null} and it's read from the entry itself
	 * @throws IOException
	 *             if the gitlink cannot be checked out
	 */
	public void checkoutGitlink(DirCacheEntry entry, String gitPath)
			throws IOException {
		limiter.recordFile();
		FS fs = cache.getRepository().getFS();
		File workingTree = cache.getRepository().getWorkTree();
		String path = gitPath != null ? gitPath : entry.getPathString();
		File gitlinkDir = new File(workingTree, path);
		File parentDir = gitlinkDir.getParentFile();
		CacheItem cachedParent = cache.safeCreateDirectory(path, parentDir,
				false);
		FileUtils.mkdirs(gitlinkDir, true);
		cachedParent.insert(path.substring(path.lastIndexOf('/') + 1),
				FileMode.GITLINK);
		entry.setLastModified(fs.lastModifiedInstant(gitlinkDir));
	}

	/**
	 * Checks out the file given by the {@link DirCacheEntry}.
	 *
	 * @param entry
	 *            {@link DirCacheEntry} to check out
	 * @param metadata
	 *            {@link CheckoutMetadata} to use for CR/LF handling and
	 *            smudge filtering
	 * @param reader
	 *            {@link ObjectReader} to use
	 * @param gitPath
	 *            the git path of the entry, if known already; otherwise
	 *            {@code null} and it's read from the entry itself
	 * @throws IOException
	 *             if the file cannot be checked out
	 */
	public void checkout(DirCacheEntry entry, CheckoutMetadata metadata,
			ObjectReader reader, String gitPath) throws IOException {
		limiter.recordFile();
		if (metadata == null) {
			metadata = CheckoutMetadata.EMPTY;
		}
		FS fs = cache.getRepository().getFS();
		String path = gitPath != null ? gitPath : entry.getPathString();
		File f = new File(cache.getRepository().getWorkTree(), path);
		File parentDir = f.getParentFile();
		boolean isSymlink = Objects.equals(entry.getFileMode(),
				FileMode.SYMLINK)
				&& options.getSymLinks() == SymLinks.TRUE;
		if (isSymlink) {
			if (limiter.hasByteLimit()) {
				// Charge exact symlink target size before loading into memory.
				limiter.recordBytes(getBlobSize(reader, entry.getObjectId()));
			}
			ObjectLoader ol = reader.open(entry.getObjectId());
			CacheItem cachedParent = cache.safeCreateDirectory(path, parentDir,
					true);
			byte[] bytes = ol.getBytes();
			String target = RawParseUtils.decode(bytes);
			if (recursiveDelete && Files.isDirectory(f.toPath(),
					LinkOption.NOFOLLOW_LINKS)) {
				FileUtils.delete(f, FileUtils.RECURSIVE);
			}
			fs.createSymLink(f, target);
			cachedParent.insert(f.getName(), FileMode.SYMLINK);
			entry.setLength(bytes.length);
			entry.setLastModified(fs.lastModifiedInstant(f));
			return;
		}

		if (limiter.hasByteLimit() && !mayShrinkDuringCheckout(metadata)) {
			// Pre-check only; actual written bytes are debited by wrapOutputStream below.
			limiter.checkBytes(getBlobSize(reader, entry.getObjectId()));
		}
		ObjectLoader ol = reader.open(entry.getObjectId());
		CacheItem cachedParent = cache.safeCreateDirectory(path, parentDir,
				true);
		File tmpFile = writeTempFile(f, parentDir, path, metadata,
				ol::openStream);

		// The entry needs to correspond to the on-disk file size. If the
		// content was filtered (either by autocrlf handling or smudge
		// filters) ask the file system again for the length. Otherwise the
		// object loader knows the size
		if (metadata.eolStreamType == EolStreamType.DIRECT
				&& metadata.smudgeFilterCommand == null) {
			entry.setLength(ol.getSize());
		} else {
			entry.setLength(tmpFile.length());
		}

		if (options.isFileMode() && fs.supportsExecute()) {
			if (FileMode.EXECUTABLE_FILE.equals(entry.getRawMode())) {
				if (!fs.canExecute(tmpFile))
					fs.setExecute(tmpFile, true);
			} else {
				if (fs.canExecute(tmpFile))
					fs.setExecute(tmpFile, false);
			}
		}
		moveTempFile(tmpFile, f, cachedParent);
		entry.setLastModified(fs.lastModifiedInstant(f));
	}

	/**
	 * Writes streamed content to {@code gitPath} in the working tree while
	 * enforcing this {@link Checkout}'s limits.
	 *
	 * @param inputStream
	 *            supplies the content to write
	 * @param metadata
	 *            {@link CheckoutMetadata} to use for CR/LF handling and smudge
	 *            filtering, or {@code null} for defaults
	 * @param gitPath
	 *            repository-relative path of the file to write
	 * @throws IOException
	 *             if {@code gitPath} is invalid, the file cannot be written, or
	 *             checkout limits are exceeded
	 * @since 8.1
	 */
	public void checkout(@NonNull StreamSupplier inputStream,
			@Nullable CheckoutMetadata metadata, @NonNull String gitPath)
			throws IOException {
		Objects.requireNonNull(inputStream);
		Objects.requireNonNull(gitPath);
		SystemReader.getInstance().checkPath(gitPath);
		File f = new File(cache.getRepository().getWorkTree(), gitPath);
		File parentDir = f.getParentFile();
		limiter.recordFile();
		if (metadata == null) {
			metadata = CheckoutMetadata.EMPTY;
		}
		FS fs = cache.getRepository().getFS();
		CacheItem cachedParent = cache.safeCreateDirectory(gitPath, parentDir,
				false);
		boolean preserveExecute = fs.supportsExecute()
				&& Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)
				&& fs.canExecute(f);
		File tmpFile = writeTempFile(f, parentDir, gitPath, metadata,
				inputStream);
		if (preserveExecute) {
			fs.setExecute(tmpFile, true);
		}
		moveTempFile(tmpFile, f, cachedParent);
	}

	private File writeTempFile(File f, File parentDir, String gitPath,
			CheckoutMetadata metadata, StreamSupplier inputStream)
			throws IOException {
		File tmpFile = createTempFile(f, parentDir);
		try (OutputStream out = limiter
				.wrapOutputStream(new FileOutputStream(tmpFile))) {
			DirCacheCheckout.getContent(cache.getRepository(), gitPath,
					metadata, inputStream, options, out);
		} catch (Throwable t) {
			try {
				FileUtils.delete(tmpFile, FileUtils.SKIP_MISSING);
			} catch (IOException cleanupEx) {
				t.addSuppressed(cleanupEx);
			}
			throw t;
		}
		return tmpFile;
	}

	private void moveTempFile(File tmpFile, File f, CacheItem cachedParent)
			throws IOException {
		try {
			boolean isDir = Files.isDirectory(f.toPath(),
					LinkOption.NOFOLLOW_LINKS);
			if (recursiveDelete && isDir) {
				FileUtils.delete(f, FileUtils.RECURSIVE);
			}
			if (cache.getRepository().isWorkTreeCaseInsensitive() && !isDir) {
				// We cannot rely on rename via Files.move() to work correctly
				// if the target exists in a case variant. For instance with JDK
				// 17 on Mac OS, the existing case-variant name is kept. On
				// Windows 11 it would work and use the name given in 'f'.
				FileUtils.delete(f, FileUtils.SKIP_MISSING);
			}
			FileUtils.rename(tmpFile, f, StandardCopyOption.ATOMIC_MOVE);
			cachedParent.remove(f.getName());
		} catch (IOException e) {
			throw new IOException(
					MessageFormat.format(JGitText.get().renameFileFailed,
							tmpFile.getPath(), f.getPath()),
					e);
		} finally {
			if (tmpFile.exists()) {
				FileUtils.delete(tmpFile);
			}
		}
	}

	/**
	 * Creates a temp file starting with the prefix "._" followed by the name of
	 * the given file, truncated to a maximum of 50 characters if necessary. The
	 * temp file is created in the given parent directory. If the last character
	 * of the truncated name is a high surrogate, it is removed to avoid
	 * creating an invalid file name. Some filesystems have a limit of 255 bytes
	 * for file names, hence the truncation to 50 characters to allow for the
	 * "._" prefix and potential multi-byte characters.
	 *
	 * @param f
	 *            file to create a temp file for
	 * @param parentDir
	 *            parent directory in which to create the temp file
	 * @return the temp file created
	 * @throws IOException
	 *             if an I/O error occurs while creating the temp file
	 */
	private File createTempFile(File f, File parentDir) throws IOException {
		final int MAXLENGTH = 50;

		String name = f.getName();
		if (name.length() > MAXLENGTH) {
			if (Character.isHighSurrogate(name.charAt(MAXLENGTH - 1))) {
				name = name.substring(0, MAXLENGTH - 1);
			} else {
				name = name.substring(0, MAXLENGTH);
			}
		}
		return File.createTempFile("._" + name, null, parentDir); //$NON-NLS-1$
	}

	private static boolean mayShrinkDuringCheckout(CheckoutMetadata metadata) {
		return metadata.smudgeFilterCommand != null
				|| metadata.eolStreamType == EolStreamType.TEXT_LF
				|| metadata.eolStreamType == EolStreamType.AUTO_LF;
	}

	private static long getBlobSize(ObjectReader reader, ObjectId blobId)
			throws IOException {
		long rawSize = reader.getObjectSize(blobId, Constants.OBJ_BLOB);
		if (rawSize < 0L) {
			throw new CorruptObjectException(blobId,
					JGitText.get().corruptObjectNegativeSize);
		}
		return rawSize;
	}
}