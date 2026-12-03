/*
 * Copyright (C) 2026, Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.dircache;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.text.MessageFormat;

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.MergeCommand.FastForwardMode;
import org.eclipse.jgit.api.MergeResult;
import org.eclipse.jgit.api.MergeResult.MergeStatus;
import org.eclipse.jgit.api.errors.FilterFailedException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.dircache.DirCacheCheckout.CheckoutMetadata;
import org.eclipse.jgit.errors.CorruptObjectException;
import org.eclipse.jgit.internal.storage.file.FileRepository;
import org.eclipse.jgit.internal.util.CheckoutLimiter;
import org.eclipse.jgit.internal.util.CheckoutLimiter.CheckoutLimitExceededException;
import org.eclipse.jgit.internal.util.CheckoutLimiter.CheckoutLimitExceededException.Reason;
import org.eclipse.jgit.junit.LocalDiskRepositoryTestCase;
import org.eclipse.jgit.junit.TestRepository;
import org.eclipse.jgit.lib.ConfigConstants;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.CoreConfig.AutoCRLF;
import org.eclipse.jgit.lib.CoreConfig.EolStreamType;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.merge.MergeStrategy;
import org.eclipse.jgit.merge.ResolveMerger;
import org.eclipse.jgit.revwalk.RevBlob;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.FileTreeIterator;
import org.junit.Before;
import org.junit.Test;
import org.junit.experimental.theories.DataPoints;
import org.junit.experimental.theories.Theories;
import org.junit.experimental.theories.Theory;
import org.junit.runner.RunWith;

/** Tests for {@link CheckoutLimits} enforcement in {@link Checkout}. */
@RunWith(Theories.class)
public class CheckoutLimitsTest extends LocalDiskRepositoryTestCase {

	@DataPoints
	public static final EolStreamType[] SHRINKING_EOL_TYPES = {
			EolStreamType.TEXT_LF, EolStreamType.AUTO_LF };

	private record CombinedMergeLimitCase(CheckoutLimits limits,
			Reason expectedReason, long expectedLimit, String expectedMessage) {
	}

	@DataPoints
	public static final CombinedMergeLimitCase[] COMBINED_MERGE_LIMIT_CASES = {
			new CombinedMergeLimitCase(
					CheckoutLimits.UNLIMITED.withMaxBytes(26L),
					Reason.BYTES_EXCEEDED, 26L,
					"Checkout exceeded maximum size of 26 bytes"),
			new CombinedMergeLimitCase(
					CheckoutLimits.UNLIMITED.withMaxFiles(1),
					Reason.FILE_COUNT_EXCEEDED, 1L,
					"Checkout exceeded maximum file count of 1") };

	private LimitedFileRepository repo;
	private File workTree;

	@Override
	@Before
	public void setUp() throws Exception {
		super.setUp();
		File gitDir = createUniqueTestGitDir(/* bare= */ false);
		workTree = gitDir.getParentFile();
		repo = new LimitedFileRepository(new FileRepositoryBuilder()
				.setWorkTree(workTree).setGitDir(gitDir).setup());
		repo.create(/* bare= */ false);
		addRepoToClose(repo);
	}

	@Test
	public void testCheckoutLimitsValidation() throws Exception {
		assertThrows(IllegalArgumentException.class,
				() -> new CheckoutLimits(-1L, 0));
		assertThrows(IllegalArgumentException.class,
				() -> new CheckoutLimits(0L, -1));
		assertThrows(IllegalArgumentException.class,
				() -> CheckoutLimits.UNLIMITED.withMaxBytes(-1L));
		assertThrows(IllegalArgumentException.class,
				() -> CheckoutLimits.UNLIMITED.withMaxFiles(-1));
		assertTrue(CheckoutLimits.UNLIMITED.isUnlimited());
		assertFalse(CheckoutLimits.UNLIMITED.withMaxBytes(10L).isUnlimited());
		assertFalse(CheckoutLimits.UNLIMITED.withMaxFiles(2).isUnlimited());
		CheckoutLimits limited = CheckoutLimits.UNLIMITED.withMaxBytes(10L)
				.withMaxFiles(2);
		assertFalse(limited.isUnlimited());
		assertTrue(limited.withMaxBytes(0L).withMaxFiles(0).isUnlimited());
		assertEquals(10L, limited.maxBytes());
		assertEquals(2, limited.maxFiles());
		assertEquals(new CheckoutLimits(10L, 2), limited);
		assertEquals(new CheckoutLimits(10L, 2).hashCode(), limited.hashCode());
		assertNotEquals(CheckoutLimits.UNLIMITED, limited);
		assertNotEquals(limited.withMaxBytes(11L), limited);
		assertNotEquals(limited.withMaxFiles(3), limited);
		CheckoutLimiter noop = CheckoutLimiter.create(CheckoutLimits.UNLIMITED);
		assertNotNull(noop);
		assertFalse(noop.hasByteLimit());
		noop.recordFile();
		noop.checkBytes(Long.MAX_VALUE);
		noop.recordBytes(Long.MAX_VALUE);
		assertThrows(IllegalArgumentException.class, () -> noop.checkBytes(-1L));
		assertThrows(IllegalArgumentException.class,
				() -> noop.recordBytes(-1L));
		OutputStream delegate = OutputStream.nullOutputStream();
		assertSame(delegate, noop.wrapOutputStream(delegate));
		repo.setCheckoutLimits(null);
		assertThrows(NullPointerException.class, () -> new Checkout(repo));
		assertThrows(NullPointerException.class,
				() -> new Checkout(repo, null, null));
	}

	@Test
	public void testCheckoutSucceedsAtExactByteAndFileLimits()
			throws Exception {
		try (TestRepository<Repository> tr = openTestRepo()) {
			tr.update("refs/heads/main", tr.commit(tr.tree(
					tr.file("a.txt", tr.blob("1234567890")),
					tr.file("b.txt", tr.blob("123456789012345")))));
		}
		repo.setCheckoutLimits(
				CheckoutLimits.UNLIMITED.withMaxBytes(25L).withMaxFiles(2));
		try (Git git = new Git(repo)) {
			git.checkout().setName("main").call();
		}
		assertEquals("1234567890", readFile("a.txt"));
		assertEquals("123456789012345", readFile("b.txt"));
	}

	@Test
	public void testCheckoutRejectsByteLimitExceeded() throws Exception {
		try (TestRepository<Repository> tr = openTestRepo()) {
			tr.update("refs/heads/main", tr.commit(tr.tree(
					tr.file("a.txt", tr.blob("1234567890")),
					tr.file("b.txt", tr.blob("123456789012345")))));
		}
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(24L));
		try (Git git = new Git(repo)) {
			assertDirectLimitCause(
					assertThrows(JGitInternalException.class,
							() -> git.checkout().setName("main").call()),
					Reason.BYTES_EXCEEDED, /* expectedLimit= */ 24L,
					"Checkout exceeded maximum size of 24 bytes");
		}
		assertEquals("1234567890", readFile("a.txt"));
		assertFalse(new File(workTree, "b.txt").exists());
		assertNull(repo.getRefDatabase().exactRef("HEAD").getObjectId());
	}

	@Test
	public void testCheckoutRejectsDuplicateBlobExceedingByteLimit()
			throws Exception {
		try (TestRepository<Repository> tr = openTestRepo()) {
			RevBlob shared = tr.blob("01234567890123456789");
			tr.update("refs/heads/main", tr.commit(
					tr.tree(tr.file("a.txt", shared), tr.file("b.txt", shared))));
		}
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(39L));
		try (Git git = new Git(repo)) {
			assertDirectLimitCause(
					assertThrows(JGitInternalException.class,
							() -> git.checkout().setName("main").call()),
					Reason.BYTES_EXCEEDED, /* expectedLimit= */ 39L,
					"Checkout exceeded maximum size of 39 bytes");
		}
		assertEquals("01234567890123456789", readFile("a.txt"));
		assertFalse(new File(workTree, "b.txt").exists());
		assertNull(repo.getRefDatabase().exactRef("HEAD").getObjectId());
	}

	@Test
	public void testCheckoutRejectsFileCountExceeded() throws Exception {
		try (TestRepository<Repository> tr = openTestRepo()) {
			tr.update("refs/heads/main", tr.commit(tr.tree(
					tr.file("a.txt", tr.blob("1234567890")),
					tr.file("b.txt", tr.blob("123456789012345")))));
		}
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxFiles(1));
		try (Git git = new Git(repo)) {
			assertDirectLimitCause(
					assertThrows(JGitInternalException.class,
							() -> git.checkout().setName("main").call()),
					Reason.FILE_COUNT_EXCEEDED, /* expectedLimit= */ 1L,
					"Checkout exceeded maximum file count of 1");
		}
		assertEquals("1234567890", readFile("a.txt"));
		assertFalse(new File(workTree, "b.txt").exists());
		assertNull(repo.getRefDatabase().exactRef("HEAD").getObjectId());
	}

	@Test
	public void testCheckoutCountsGitlinkAsOneFileZeroBytes() throws Exception {
		try (TestRepository<Repository> tr = openTestRepo()) {
			DirCacheEntry gitlink = new DirCacheEntry("sub");
			gitlink.setFileMode(FileMode.GITLINK);
			gitlink.setObjectId(ObjectId.fromString(
					"1111111111111111111111111111111111111111"));
			tr.update("refs/heads/one", tr.commit(
					tr.tree(tr.file("a.txt", tr.blob("12345")), gitlink)));
		}
		repo.setCheckoutLimits(
				CheckoutLimits.UNLIMITED.withMaxBytes(5L).withMaxFiles(2));
		try (Git git = new Git(repo)) {
			git.checkout().setName("one").call();
		}
		assertEquals("12345", readFile("a.txt"));
		assertTrue(new File(workTree, "sub").isDirectory());
	}

	@Test
	public void testCheckoutGitlinkRejectsFileCountExceeded() throws Exception {
		try (TestRepository<Repository> tr = openTestRepo()) {
			DirCacheEntry gitlink = new DirCacheEntry("sub");
			gitlink.setFileMode(FileMode.GITLINK);
			gitlink.setObjectId(ObjectId.fromString(
					"1111111111111111111111111111111111111111"));
			tr.update("refs/heads/one", tr.commit(
					tr.tree(tr.file("a.txt", tr.blob("12345")), gitlink)));
		}
		repo.setCheckoutLimits(
				CheckoutLimits.UNLIMITED.withMaxBytes(5L).withMaxFiles(1));
		try (Git git = new Git(repo)) {
			assertDirectLimitCause(
					assertThrows(JGitInternalException.class,
							() -> git.checkout().setName("one").call()),
					Reason.FILE_COUNT_EXCEEDED, /* expectedLimit= */ 1L,
					"Checkout exceeded maximum file count of 1");
		}
	}

	@Test
	public void testCheckoutSymlinkRejectsByteLimit() throws Exception {
		assumeTrue(repo.getFS().supportsSymlinks());
		try (TestRepository<Repository> tr = openTestRepo()) {
			DirCacheEntry link = new DirCacheEntry("link");
			link.setFileMode(FileMode.SYMLINK);
			link.setObjectId(tr.blob("target/path/12345")); // 17 bytes
			tr.update("refs/heads/main", tr.commit(tr.tree(link)));
		}
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(16L));
		try (Git git = new Git(repo)) {
			assertDirectLimitCause(
					assertThrows(JGitInternalException.class,
							() -> git.checkout().setName("main").call()),
					Reason.BYTES_EXCEEDED, /* expectedLimit= */ 16L,
					"Checkout exceeded maximum size of 16 bytes");
		}
		assertFalse(Files.exists(new File(workTree, "link").toPath(),
				LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	public void testCheckoutSymlinkDebitsCumulativeByteBudget()
			throws Exception {
		assumeTrue(repo.getFS().supportsSymlinks());
		try (TestRepository<Repository> tr = openTestRepo()) {
			DirCacheEntry link = new DirCacheEntry("link");
			link.setFileMode(FileMode.SYMLINK);
			link.setObjectId(tr.blob("target/path/12345")); // 17 bytes
			tr.update("refs/heads/main", tr.commit(
					tr.tree(link, tr.file("z.txt", tr.blob("12345")))));
		}
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(21L));
		try (Git git = new Git(repo)) {
			assertDirectLimitCause(
					assertThrows(JGitInternalException.class,
							() -> git.checkout().setName("main").call()),
					Reason.BYTES_EXCEEDED, /* expectedLimit= */ 21L,
					"Checkout exceeded maximum size of 21 bytes");
		}
	}

	@Test
	public void testCheckoutSymlinkSucceedsAtExactCumulativeByteBudget()
			throws Exception {
		assumeTrue(repo.getFS().supportsSymlinks());
		try (TestRepository<Repository> tr = openTestRepo()) {
			DirCacheEntry link = new DirCacheEntry("link");
			link.setFileMode(FileMode.SYMLINK);
			link.setObjectId(tr.blob("target/path/12345")); // 17 bytes
			tr.update("refs/heads/main", tr.commit(
					tr.tree(link, tr.file("z.txt", tr.blob("12345")))));
		}
		repo.setCheckoutLimits(
				CheckoutLimits.UNLIMITED.withMaxBytes(22L).withMaxFiles(2));
		try (Git git = new Git(repo)) {
			git.checkout().setName("main").call();
		}
		assertTrue(Files.isSymbolicLink(new File(workTree, "link").toPath()));
		assertEquals("12345", readFile("z.txt"));
	}

	@Test
	public void testCheckoutRejectsCrlfExpansionAndDeletesTempFile()
			throws Exception {
		String attrs = "*.txt text eol=crlf\n"; // 20 bytes
		String lf = "\n".repeat(16); // 16 raw -> 32 bytes CRLF on disk
		try (TestRepository<Repository> tr = openTestRepo()) {
			tr.update("refs/heads/main", tr.commit(tr.tree(
					tr.file(".gitattributes", tr.blob(attrs)),
					tr.file("data.txt", tr.blob(lf)))));
		}
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(51L));
		try (Git git = new Git(repo)) {
			assertDirectLimitCause(
					assertThrows(JGitInternalException.class,
							() -> git.checkout().setName("main").call()),
					Reason.BYTES_EXCEEDED, /* expectedLimit= */ 51L,
					"Checkout exceeded maximum size of 51 bytes");
		}
		assertEquals(attrs, readFile(".gitattributes"));
		assertFalse(new File(workTree, "data.txt").exists());
		assertNoTempFiles();
	}

	@Theory
	public void testCheckoutLfShrinkageAtMaxBytes(EolStreamType eolStreamType)
			throws Exception {
		// Fill AutoLFOutputStream's RawText sniff buffer with LF-only text so
		// AUTO_LF converts the trailing CRLF bytes rather than passing through.
		String lfPrefix = "a\n".repeat((RawText.getBufferSize() + 1) / 2);
		long writtenBytes = lfPrefix.length() + 16L;
		RevBlob crlfBlob;
		try (TestRepository<Repository> tr = openTestRepo()) {
			crlfBlob = tr.blob(lfPrefix + "\r\n".repeat(16));
		}
		DirCacheEntry entry = new DirCacheEntry("data.txt");
		entry.setFileMode(FileMode.REGULAR_FILE);
		entry.setObjectId(crlfBlob);
		repo.setCheckoutLimits(
				CheckoutLimits.UNLIMITED.withMaxBytes(writtenBytes));
		Checkout checkout = new Checkout(repo);
		try (ObjectReader reader = repo.newObjectReader()) {
			checkout.checkout(entry,
					new CheckoutMetadata(eolStreamType,
							/* smudgeFilterCommand= */ null),
					reader, /* gitPath= */ null);
		}
		assertEquals(lfPrefix + "\n".repeat(16), readFile("data.txt"));
	}

	@Theory
	public void testCheckoutLfShrinkageExceedsMaxBytes(
			EolStreamType eolStreamType) throws Exception {
		String lfPrefix = "a\n".repeat((RawText.getBufferSize() + 1) / 2);
		long maxBytes = lfPrefix.length() + 15L;
		RevBlob crlfBlob;
		try (TestRepository<Repository> tr = openTestRepo()) {
			crlfBlob = tr.blob(lfPrefix + "\r\n".repeat(16));
		}
		DirCacheEntry entry = new DirCacheEntry("data.txt");
		entry.setFileMode(FileMode.REGULAR_FILE);
		entry.setObjectId(crlfBlob);
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(maxBytes));
		Checkout checkout = new Checkout(repo);
		try (ObjectReader reader = repo.newObjectReader()) {
			CheckoutLimitExceededException thrown = assertThrows(
					CheckoutLimitExceededException.class,
					() -> checkout.checkout(entry,
							new CheckoutMetadata(eolStreamType,
									/* smudgeFilterCommand= */ null),
							reader, /* gitPath= */ null));
			assertEquals(Reason.BYTES_EXCEEDED, thrown.getReason());
			assertEquals(maxBytes, thrown.getLimit());
			assertEquals(
					MessageFormat.format(
							"Checkout exceeded maximum size of {0} bytes",
							Long.valueOf(maxBytes)),
					thrown.getMessage());
		}
		assertFalse(new File(workTree, "data.txt").exists());
		assertNoTempFiles();
	}

	@Test
	public void testCheckoutExplicitLimitsConstructorOverridesRepoLimits()
			throws Exception {
		RevBlob blobA;
		RevBlob blobB;
		try (TestRepository<Repository> tr = openTestRepo()) {
			blobA = tr.blob("123456");
			blobB = tr.blob("abcdef");
		}
		repo.setCheckoutLimits(
				CheckoutLimits.UNLIMITED.withMaxBytes(5L).withMaxFiles(1));
		Checkout unlimited = new Checkout(repo, null, CheckoutLimits.UNLIMITED);
		DirCacheEntry entryA = new DirCacheEntry("a.txt");
		entryA.setFileMode(FileMode.REGULAR_FILE);
		entryA.setObjectId(blobA);
		DirCacheEntry entryB = new DirCacheEntry("b.txt");
		entryB.setFileMode(FileMode.REGULAR_FILE);
		entryB.setObjectId(blobB);
		try (ObjectReader reader = repo.newObjectReader()) {
			unlimited.checkout(entryA, CheckoutMetadata.EMPTY, reader, "a.txt");
			unlimited.checkout(entryB, CheckoutMetadata.EMPTY, reader, "b.txt");
		}
		assertEquals("123456", readFile("a.txt"));
		assertEquals("abcdef", readFile("b.txt"));
	}

	@Test
	public void testCheckoutStreamSupplierEnforcesLimitsAndPreservesTargetOnFailure()
			throws Exception {
		File target = new File(workTree, "script.sh");
		Files.writeString(target.toPath(), "orig", UTF_8);

		Checkout checkout = new Checkout(repo, null,
				CheckoutLimits.UNLIMITED.withMaxBytes(8L).withMaxFiles(2));
		checkout.checkout(
				() -> new ByteArrayInputStream("echo hi\n".getBytes(UTF_8)),
				CheckoutMetadata.EMPTY, "script.sh");
		assertEquals("echo hi\n", readFile("script.sh"));

		// Second write exceeds remaining byte budget (0 bytes left); target
		// must stay intact and no temp file may remain.
		CheckoutLimitExceededException thrown = assertThrows(
				CheckoutLimitExceededException.class,
				() -> checkout.checkout(
						() -> new ByteArrayInputStream("x".getBytes(UTF_8)),
						CheckoutMetadata.EMPTY, "script.sh"));
		assertEquals(Reason.BYTES_EXCEEDED, thrown.getReason());
		assertEquals(8L, thrown.getLimit());
		assertEquals("echo hi\n", readFile("script.sh"));
		assertNoTempFiles();

		// File-count limit triggers before writing.
		Checkout oneFile = new Checkout(repo, null,
				CheckoutLimits.UNLIMITED.withMaxFiles(1));
		oneFile.checkout(
				() -> new ByteArrayInputStream("a".getBytes(UTF_8)),
				CheckoutMetadata.EMPTY, "script.sh");
		CheckoutLimitExceededException fileThrown = assertThrows(
				CheckoutLimitExceededException.class,
				() -> oneFile.checkout(
						() -> new ByteArrayInputStream("b".getBytes(UTF_8)),
						CheckoutMetadata.EMPTY, "script.sh"));
		assertEquals(Reason.FILE_COUNT_EXCEEDED, fileThrown.getReason());
		assertEquals(1L, fileThrown.getLimit());
		assertEquals("a", readFile("script.sh"));
		assertNoTempFiles();
	}

	@Test
	public void testCheckoutStreamSupplierRejectsInvalidGitPaths()
			throws Exception {
		Checkout checkout = new Checkout(repo, null,
				CheckoutLimits.UNLIMITED.withMaxFiles(1));
		String[] invalidPaths = { "", "/abs.txt", "../escape.txt",
				".git/config" };
		for (String invalidPath : invalidPaths) {
			assertThrows(CorruptObjectException.class,
					() -> checkout.checkout(
							() -> new ByteArrayInputStream(
									"bad".getBytes(UTF_8)),
							CheckoutMetadata.EMPTY, invalidPath));
		}
		assertFalse(new File(workTree.getParentFile(), "escape.txt").exists());
		// Rejected paths must not consume the file-count budget.
		checkout.checkout(
				() -> new ByteArrayInputStream("ok".getBytes(UTF_8)),
				CheckoutMetadata.EMPTY, "valid.txt");
		assertEquals("ok", readFile("valid.txt"));
	}

	@Test
	public void testCheckoutStreamSupplierPreservesExecuteBitRegardlessOfFileModeConfig()
			throws Exception {
		assumeTrue(repo.getFS().supportsExecute());
		File target = new File(workTree, "script.sh");
		Files.writeString(target.toPath(), "orig", UTF_8);
		repo.getFS().setExecute(target, true);

		repo.getConfig().setBoolean(ConfigConstants.CONFIG_CORE_SECTION, null,
				ConfigConstants.CONFIG_KEY_FILEMODE, false);
		new Checkout(repo, null, CheckoutLimits.UNLIMITED).checkout(
				() -> new ByteArrayInputStream("updated-1\n".getBytes(UTF_8)),
				CheckoutMetadata.EMPTY, "script.sh");
		assertEquals("updated-1\n", readFile("script.sh"));
		assertTrue(repo.getFS().canExecute(target));

		repo.getConfig().setBoolean(ConfigConstants.CONFIG_CORE_SECTION, null,
				ConfigConstants.CONFIG_KEY_FILEMODE, true);
		new Checkout(repo, null, CheckoutLimits.UNLIMITED).checkout(
				() -> new ByteArrayInputStream("updated-2\n".getBytes(UTF_8)),
				CheckoutMetadata.EMPTY, "script.sh");
		assertEquals("updated-2\n", readFile("script.sh"));
		assertTrue(repo.getFS().canExecute(target));
	}

	@Test
	public void testCheckoutStreamSupplierReplacesSymlinkWithoutCopyingExecuteBit()
			throws Exception {
		assumeTrue(repo.getFS().supportsSymlinks());
		assumeTrue(repo.getFS().supportsExecute());
		File externalDir = createTempDirectory("checkout-symlink-target");
		File externalTarget = new File(externalDir, "external.sh");
		Files.writeString(externalTarget.toPath(), "external-orig\n", UTF_8);
		repo.getFS().setExecute(externalTarget, true);
		assertTrue(repo.getFS().canExecute(externalTarget));

		File link = new File(workTree, "script.sh");
		repo.getFS().createSymLink(link, externalTarget.getAbsolutePath());
		assertTrue(Files.isSymbolicLink(link.toPath()));

		new Checkout(repo, null, CheckoutLimits.UNLIMITED).checkout(
				() -> new ByteArrayInputStream("replaced\n".getBytes(UTF_8)),
				CheckoutMetadata.EMPTY, "script.sh");

		assertEquals("external-orig\n",
				Files.readString(externalTarget.toPath(), UTF_8));
		assertTrue(repo.getFS().canExecute(externalTarget));
		assertFalse(Files.isSymbolicLink(link.toPath()));
		assertTrue(
				Files.isRegularFile(link.toPath(), LinkOption.NOFOLLOW_LINKS));
		assertFalse(repo.getFS().canExecute(link));
		assertEquals("replaced\n", readFile("script.sh"));
		assertNoTempFiles();
	}

	@Theory
	public void testMergeThreeWayEnforcesCombinedLimitsAcrossContentMergeAndTheirs(
			CombinedMergeLimitCase testCase) throws Exception {
		RevBlob oursF1Blob;
		RevCommit ours;
		try (TestRepository<Repository> tr = openTestRepo();
				Git git = new Git(repo)) {
			oursF1Blob = tr.blob("ours\nbase\n");
			RevCommit base = tr.commit().add("f1.txt", "base\n")
					.add("deleted.txt", "keep\n").create();
			ours = tr.commit().parent(base).add("f1.txt", oursF1Blob).create();
			RevCommit theirs = tr.commit().parent(base)
					.add("f1.txt", "base\ntheirs\n")
					.add("theirs.txt", "1234567890").rm("deleted.txt")
					.create();
			tr.update("refs/heads/ours", ours);
			tr.update("refs/heads/theirs", theirs);
			git.checkout().setName("ours").call();

			// Merged f1.txt ("ours\nbase\ntheirs\n", 17 bytes) + theirs.txt
			// (10 bytes) = 27 bytes across 2 written files.
			repo.setCheckoutLimits(testCase.limits());
			JGitInternalException thrown = assertThrows(
					JGitInternalException.class,
					() -> git.merge().setCommit(false)
							.setFastForward(FastForwardMode.FF)
							.include(repo.exactRef("refs/heads/theirs"))
							.call());
			assertLimitCause(thrown, testCase.expectedReason(),
					testCase.expectedLimit(), testCase.expectedMessage());
		}
		// Limit failures revert earlier working-tree writes, and HEAD and the
		// index stay at ours.
		assertEquals("ours\nbase\n", readFile("f1.txt"));
		assertEquals("keep\n", readFile("deleted.txt"));
		assertFalse(new File(workTree, "theirs.txt").exists());
		assertEquals(ours.getId(), repo.resolve(Constants.HEAD));
		DirCache dc = repo.readDirCache();
		assertEquals(oursF1Blob.getId(), dc.getEntry("f1.txt").getObjectId());
		assertNull(dc.getEntry("theirs.txt"));
		assertNoTempFiles();
	}

	@Test
	public void testMergeThreeWaySucceedsAtExactCombinedByteAndFileLimits()
			throws Exception {
		try (TestRepository<Repository> tr = openTestRepo();
				Git git = new Git(repo)) {
			RevCommit base = tr.commit().add("f1.txt", "base\n").create();
			RevCommit ours = tr.commit().parent(base)
					.add("f1.txt", "ours\nbase\n").create();
			RevCommit theirs = tr.commit().parent(base)
					.add("f1.txt", "base\ntheirs\n")
					.add("theirs.txt", "1234567890").create();
			tr.update("refs/heads/ours", ours);
			tr.update("refs/heads/theirs", theirs);
			git.checkout().setName("ours").call();

			repo.setCheckoutLimits(
					CheckoutLimits.UNLIMITED.withMaxBytes(27L).withMaxFiles(2));
			MergeResult result = git.merge().setCommit(false)
					.setFastForward(FastForwardMode.FF)
					.include(repo.exactRef("refs/heads/theirs")).call();
			assertEquals(MergeStatus.MERGED_NOT_COMMITTED,
					result.getMergeStatus());
		}
		assertEquals("ours\nbase\ntheirs\n", readFile("f1.txt"));
		assertEquals("1234567890", readFile("theirs.txt"));
	}

	@Test
	public void testMergeThreeWayUpdateFileWithContentCrlfOverflowLeavesOriginalIntact()
			throws Exception {
		repo.getConfig().setEnum(ConfigConstants.CONFIG_CORE_SECTION, null,
				ConfigConstants.CONFIG_KEY_AUTOCRLF, AutoCRLF.TRUE);
		try (TestRepository<Repository> tr = openTestRepo();
				Git git = new Git(repo)) {
			RevCommit base = tr.commit().add("f1.txt", "a\nb\nc\n").create();
			RevCommit ours = tr.commit().parent(base)
					.add("f1.txt", "1\na\nb\nc\n").create();
			RevCommit theirs = tr.commit().parent(base)
					.add("f1.txt", "a\nb\nc\n2\n").create();
			tr.update("refs/heads/ours", ours);
			tr.update("refs/heads/theirs", theirs);
			git.checkout().setName("ours").call();
			assertEquals("1\r\na\r\nb\r\nc\r\n", readFile("f1.txt"));

			// Merged LF output is 10 bytes (fits doMerge temp buffer under 12),
			// while CRLF output in updateFileWithContent is 15 bytes.
			repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(12L));
			JGitInternalException thrown = assertThrows(
					JGitInternalException.class,
					() -> git.merge().setCommit(false)
							.setFastForward(FastForwardMode.FF)
							.include(repo.exactRef("refs/heads/theirs"))
							.call());
			assertLimitCause(thrown, Reason.BYTES_EXCEEDED, 12L,
					"Checkout exceeded maximum size of 12 bytes");
		}
		assertEquals("1\r\na\r\nb\r\nc\r\n", readFile("f1.txt"));
		assertNoTempFiles();
	}

	@Test
	public void testMergeThreeWayRevertsWhenExternalSmudgeFilterExceedsLimit()
			throws Exception {
		RevCommit ours;
		RevCommit theirs;
		try (TestRepository<Repository> tr = openTestRepo();
				Git git = new Git(repo)) {
			RevCommit base = tr.commit()
					.add(".gitattributes", "f2.txt filter=dbl\n")
					.add("f1.txt", "a\n").add("f2.txt", "b\n").create();
			ours = tr.commit().parent(base).add("f1.txt", "1\na\n").create();
			theirs = tr.commit().parent(base).add("f1.txt", "a\n2\n")
					.add("f2.txt", "b\nc\n").create();
			tr.update("refs/heads/ours", ours);
			tr.update("refs/heads/theirs", theirs);
			git.checkout().setName("ours").call();
		}
		// The smudge filter doubles every line, so checking out theirs'
		// f2.txt (4 bytes) writes 8 bytes. With 12 bytes, the merged f1.txt
		// (6 bytes) is written and the filter output exceeds the limit.
		repo.getConfig().setString(ConfigConstants.CONFIG_FILTER_SECTION,
				"dbl", "smudge", "sed p");
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(12L));
		ResolveMerger merger = (ResolveMerger) MergeStrategy.RESOLVE
				.newMerger(repo);
		merger.setWorkingTreeIterator(new FileTreeIterator(repo));
		merger.setAttributesNodeProvider(repo.createAttributesNodeProvider());
		IOException thrown = assertThrows(IOException.class,
				() -> merger.merge(ours, theirs));
		assertTrue(thrown.getCause() instanceof FilterFailedException);
		assertTrue(thrown.getCause()
				.getCause() instanceof CheckoutLimitExceededException);
		assertEquals("1\na\n", readFile("f1.txt"));
		assertEquals("b\n", readFile("f2.txt"));
		assertNoTempFiles();
	}

	@Test
	public void testMergeThreeWayDoMergeTempBufferEnforcesByteLimit()
			throws Exception {
		repo.getConfig().setInt(ConfigConstants.CONFIG_MERGE_SECTION, null,
				ConfigConstants.CONFIG_KEY_IN_CORE_LIMIT, 1);
		RevCommit ours;
		RevCommit theirs;
		try (TestRepository<Repository> tr = openTestRepo()) {
			RevCommit base = tr.commit().add("f1.txt", "base\n").create();
			ours = tr.commit().parent(base).add("f1.txt", "ours-line\n")
					.create();
			theirs = tr.commit().parent(base).add("f1.txt", "theirs-line\n")
					.create();
		}

		// inCoreLimit=1 spills TemporaryBuffer.LocalFile to a .buf file in
		// .git/ before hitting the 20-byte cap, and inCore=true bypasses
		// working-tree Checkout so only doMerge()'s mergeBufferLimiter enforces
		// the limit and triggers buf.destroy() cleanup.
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(20L));
		CheckoutLimitExceededException thrown = assertThrows(
				CheckoutLimitExceededException.class,
				() -> MergeStrategy.RESOLVE.newMerger(repo, /* inCore= */ true)
						.merge(ours, theirs));
		assertEquals(Reason.BYTES_EXCEEDED, thrown.getReason());
		assertEquals(20L, thrown.getLimit());
		assertEquals("Checkout exceeded maximum size of 20 bytes",
				thrown.getMessage());
		File[] tempBufs = repo.getDirectory()
				.listFiles((_, name) -> name.endsWith(".buf"));
		assertNotNull(tempBufs);
		assertEquals(0, tempBufs.length);
	}

	@Test
	public void testMergeRevertModifiedFilesIgnoresCheckoutLimits()
			throws Exception {
		try (TestRepository<Repository> tr = openTestRepo();
				Git git = new Git(repo)) {
			RevCommit base = tr.commit()
					.add("a_merged.txt", "keep\nremoved-by-theirs-long-line\n")
					.add("z_dirty.txt", "base\n").create();
			RevCommit ours = tr.commit().parent(base)
					.add("a_merged.txt",
							"ours\nkeep\nremoved-by-theirs-long-line\n")
					.add("z_dirty.txt", "base\n").create();
			RevCommit theirs = tr.commit().parent(base)
					.add("a_merged.txt", "keep\n")
					.add("z_dirty.txt", "theirs\n").create();
			tr.update("refs/heads/ours", ours);
			tr.update("refs/heads/theirs", theirs);
			git.checkout().setName("ours").call();
			Files.writeString(new File(workTree, "z_dirty.txt").toPath(),
					"dirty-local", UTF_8);

			// Merged a_merged.txt ("ours\nkeep\n", 10 bytes) consumes the full
			// budget while reverting restores 38 bytes (> 10 bytes).
			repo.setCheckoutLimits(
					CheckoutLimits.UNLIMITED.withMaxBytes(10L).withMaxFiles(1));
			MergeResult result = git.merge().setCommit(false)
					.setFastForward(FastForwardMode.FF)
					.include(repo.exactRef("refs/heads/theirs")).call();
			assertEquals(MergeStatus.FAILED, result.getMergeStatus());
		}
		assertEquals("ours\nkeep\nremoved-by-theirs-long-line\n",
				readFile("a_merged.txt"));
		assertEquals("dirty-local", readFile("z_dirty.txt"));
	}

	@Test
	public void testInCoreMergeEnforcesCumulativeBufferBytesAcrossFiles()
			throws Exception {
		RevCommit ours;
		RevCommit theirs;
		try (TestRepository<Repository> tr = openTestRepo()) {
			RevCommit base = tr.commit()
					.add("a.txt", "base\n")
					.add("b.txt", "base\n").create();
			ours = tr.commit().parent(base)
					.add("a.txt", "ours\nbase\n")
					.add("b.txt", "ours\nbase\n")
					.add("only-ours.txt", "ours-only\n").create();
			theirs = tr.commit().parent(base)
					.add("a.txt", "base\ntheirs\n")
					.add("b.txt", "base\ntheirs\n")
					.add("only-theirs.txt", "theirs-only\n").create();
		}
		// Two content-merged files (17 bytes each = 34 bytes); in-core merges
		// enforce cumulative buffer bytes and do not consume working-tree maxFiles.
		repo.setCheckoutLimits(
				CheckoutLimits.UNLIMITED.withMaxBytes(34L).withMaxFiles(1));
		assertTrue(MergeStrategy.RESOLVE.newMerger(repo, /* inCore= */ true)
				.merge(ours, theirs));

		// Cumulative byte cap catches two 17-byte merged files under maxBytes=33.
		repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(33L));
		CheckoutLimitExceededException byteThrown = assertThrows(
				CheckoutLimitExceededException.class,
				() -> MergeStrategy.RESOLVE.newMerger(repo, /* inCore= */ true)
						.merge(ours, theirs));
		assertEquals(Reason.BYTES_EXCEEDED, byteThrown.getReason());
		assertEquals(33L, byteThrown.getLimit());
	}

	@Test
	public void testRecursiveCrissCrossMergeEnforcesCumulativeBufferBytes()
			throws Exception {
		try (TestRepository<Repository> tr = openTestRepo();
				Git git = new Git(repo)) {
			RevCommit root = tr.commit().add("f.txt", "base\n").create();
			RevCommit b1 = tr.commit().parent(root)
					.add("f.txt", "b1\nbase\n").create();
			RevCommit b2 = tr.commit().parent(root)
					.add("f.txt", "base\nb2\n").create();
			// Criss-cross: ours and theirs both descend from b1 and b2, forcing
			// RecursiveMerger to synthesize a virtual merge base via doMerge()
			// (11 bytes: "b1\nbase\nb2\n") before merging ours and theirs
			// (23 bytes: "ours\nb1\nbase\nb2\ntheirs\n").
			RevCommit ours = tr.commit().parent(b1).parent(b2)
					.add("f.txt", "ours\nb1\nbase\nb2\n").create();
			RevCommit theirs = tr.commit().parent(b2).parent(b1)
					.add("f.txt", "b1\nbase\nb2\ntheirs\n").create();
			tr.update("refs/heads/ours", ours);
			tr.update("refs/heads/theirs", theirs);
			git.checkout().setName("ours").call();

			// Combined across virtual base (11) + final merge (23) = 34 bytes:
			// 33 fails, 34 passes.
			repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(33L));
			JGitInternalException thrown = assertThrows(
					JGitInternalException.class,
					() -> git.merge().setCommit(false)
							.setStrategy(MergeStrategy.RECURSIVE)
							.setFastForward(FastForwardMode.FF)
							.include(repo.exactRef("refs/heads/theirs"))
							.call());
			assertLimitCause(thrown, Reason.BYTES_EXCEEDED, 33L,
					"Checkout exceeded maximum size of 33 bytes");
			assertEquals("ours\nb1\nbase\nb2\n", readFile("f.txt"));
			assertNoTempFiles();

			repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxBytes(34L));
			MergeResult result = git.merge().setCommit(false)
					.setStrategy(MergeStrategy.RECURSIVE)
					.setFastForward(FastForwardMode.FF)
					.include(repo.exactRef("refs/heads/theirs")).call();
			assertEquals(MergeStatus.MERGED_NOT_COMMITTED,
					result.getMergeStatus());
		}
		assertEquals("ours\nb1\nbase\nb2\ntheirs\n", readFile("f.txt"));
		assertNoTempFiles();
	}

	@Test
	public void testRecursiveCrissCrossMergeEnforcesWorkingTreeFileLimitAcrossMultipleFiles()
			throws Exception {
		try (TestRepository<Repository> tr = openTestRepo();
				Git git = new Git(repo)) {
			RevCommit root = tr.commit()
					.add("f1.txt", "base\n")
					.add("f2.txt", "base\n").create();
			RevCommit b1 = tr.commit().parent(root)
					.add("f1.txt", "b1\nbase\n")
					.add("f2.txt", "b1\nbase\n").create();
			RevCommit b2 = tr.commit().parent(root)
					.add("f1.txt", "base\nb2\n")
					.add("f2.txt", "base\nb2\n").create();
			RevCommit ours = tr.commit().parent(b1).parent(b2)
					.add("f1.txt", "ours\nb1\nbase\nb2\n")
					.add("f2.txt", "ours\nb1\nbase\nb2\n").create();
			RevCommit theirs = tr.commit().parent(b2).parent(b1)
					.add("f1.txt", "b1\nbase\nb2\ntheirs\n")
					.add("f2.txt", "b1\nbase\nb2\ntheirs\n").create();
			tr.update("refs/heads/ours", ours);
			tr.update("refs/heads/theirs", theirs);
			git.checkout().setName("ours").call();

			// Two content-merged files in both virtual base and final merge:
			// maxFiles(1) fails on the 2nd working-tree write (not in-core).
			repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxFiles(1));
			JGitInternalException thrown = assertThrows(
					JGitInternalException.class,
					() -> git.merge().setCommit(false)
							.setStrategy(MergeStrategy.RECURSIVE)
							.setFastForward(FastForwardMode.FF)
							.include(repo.exactRef("refs/heads/theirs"))
							.call());
			assertLimitCause(thrown, Reason.FILE_COUNT_EXCEEDED, 1L,
					"Checkout exceeded maximum file count of 1");
			assertEquals("ours\nb1\nbase\nb2\n", readFile("f1.txt"));
			assertEquals("ours\nb1\nbase\nb2\n", readFile("f2.txt"));
			assertNoTempFiles();

			// Virtual-base merges do not charge working-tree maxFiles, so
			// maxFiles(2) succeeds for 2 working-tree content-merged files.
			repo.setCheckoutLimits(CheckoutLimits.UNLIMITED);
			git.checkout().setForced(true).setName("ours").call();
			repo.setCheckoutLimits(CheckoutLimits.UNLIMITED.withMaxFiles(2));
			MergeResult result = git.merge().setCommit(false)
					.setStrategy(MergeStrategy.RECURSIVE)
					.setFastForward(FastForwardMode.FF)
					.include(repo.exactRef("refs/heads/theirs")).call();
			assertEquals(MergeStatus.MERGED_NOT_COMMITTED,
					result.getMergeStatus());
		}
		assertEquals("ours\nb1\nbase\nb2\ntheirs\n", readFile("f1.txt"));
		assertEquals("ours\nb1\nbase\nb2\ntheirs\n", readFile("f2.txt"));
		assertNoTempFiles();
	}

	private TestRepository<Repository> openTestRepo() throws IOException {
		repo.incrementOpen();
		return new TestRepository<>(repo);
	}

	private String readFile(String relativePath) throws IOException {
		return Files.readString(new File(workTree, relativePath).toPath(),
				UTF_8);
	}

	private void assertNoTempFiles() {
		File[] tempFiles = workTree
				.listFiles((_, name) -> name.startsWith("._"));
		assertNotNull(tempFiles);
		assertEquals(0, tempFiles.length);
	}

	private static void assertDirectLimitCause(Throwable thrown,
			Reason expectedReason, long expectedLimit, String expectedMessage) {
		assertEquals(expectedMessage, thrown.getMessage());
		assertLimitCause(thrown, expectedReason, expectedLimit,
				expectedMessage);
	}

	private static void assertLimitCause(Throwable thrown,
			Reason expectedReason, long expectedLimit, String expectedMessage) {
		Throwable cause = thrown.getCause();
		assertTrue("Expected direct CheckoutLimitExceededException cause, got: "
				+ cause, cause instanceof CheckoutLimitExceededException);
		CheckoutLimitExceededException e = (CheckoutLimitExceededException) cause;
		assertEquals(expectedReason, e.getReason());
		assertEquals(expectedLimit, e.getLimit());
		assertEquals(expectedMessage, e.getMessage());
	}

	private static final class LimitedFileRepository extends FileRepository {
		private volatile CheckoutLimits limits = CheckoutLimits.UNLIMITED;

		LimitedFileRepository(FileRepositoryBuilder builder)
				throws IOException {
			super(builder);
		}

		void setCheckoutLimits(CheckoutLimits limits) {
			this.limits = limits;
		}

		@Override
		@NonNull
		public CheckoutLimits getCheckoutLimits() {
			return limits;
		}
	}
}
