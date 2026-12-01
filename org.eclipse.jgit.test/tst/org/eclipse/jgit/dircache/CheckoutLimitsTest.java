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

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.text.MessageFormat;

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.dircache.DirCacheCheckout.CheckoutMetadata;
import org.eclipse.jgit.internal.storage.file.FileRepository;
import org.eclipse.jgit.internal.util.CheckoutLimiter;
import org.eclipse.jgit.internal.util.CheckoutLimiter.CheckoutLimitExceededException;
import org.eclipse.jgit.internal.util.CheckoutLimiter.CheckoutLimitExceededException.Reason;
import org.eclipse.jgit.junit.LocalDiskRepositoryTestCase;
import org.eclipse.jgit.junit.TestRepository;
import org.eclipse.jgit.lib.CoreConfig.EolStreamType;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevBlob;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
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
				.listFiles((dir, name) -> name.startsWith("._"));
		assertNotNull(tempFiles);
		assertEquals(0, tempFiles.length);
	}

	private static void assertDirectLimitCause(Throwable thrown,
			Reason expectedReason, long expectedLimit, String expectedMessage) {
		assertEquals(expectedMessage, thrown.getMessage());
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
