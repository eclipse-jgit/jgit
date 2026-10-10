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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.eclipse.jgit.api.MergeCommand.FastForwardMode;
import org.eclipse.jgit.api.ResetCommand.ResetType;
import org.eclipse.jgit.api.errors.InvalidConfigurationException;
import org.eclipse.jgit.blame.BlameResult;
import org.eclipse.jgit.diff.RawTextComparator;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.internal.storage.dfs.DfsRepositoryDescription;
import org.eclipse.jgit.internal.storage.dfs.InMemoryRepository;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.junit.TestRepository;
import org.eclipse.jgit.lib.ConfigConstants;
import org.eclipse.jgit.lib.CoreConfig.AutoCRLF;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.storage.file.FileBasedConfig;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.util.FS;
import org.eclipse.jgit.util.FileUtils;
import org.junit.Test;

/**
 * Unit tests of {@link BlameCommand}
 */
public class BlameCommandTest extends RepositoryTestCase {

	private static String join(String... lines) {
		StringBuilder joined = new StringBuilder();
		for (String line : lines)
			joined.append(line).append('\n');
		return joined.toString();
	}

	@Test
	public void testSingleRevision() throws Exception {
		try (Git git = new Git(db)) {
			String[] content = new String[] { "first", "second", "third" };

			writeTrashFile("file.txt", join(content));
			git.add().addFilepattern("file.txt").call();
			RevCommit commit = git.commit().setMessage("create file").call();

			BlameCommand command = new BlameCommand(db);
			command.setFilePath("file.txt");
			BlameResult lines = command.call();
			assertNotNull(lines);
			assertEquals(3, lines.getResultContents().size());

			for (int i = 0; i < 3; i++) {
				assertEquals(commit, lines.getSourceCommit(i));
				assertEquals(i, lines.getSourceLine(i));
			}
		}
	}

	@Test
	public void testTwoRevisions() throws Exception {
		try (Git git = new Git(db)) {
			String[] content1 = new String[] { "first", "second" };
			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			RevCommit commit1 = git.commit().setMessage("create file").call();

			String[] content2 = new String[] { "first", "second", "third" };
			writeTrashFile("file.txt", join(content2));
			git.add().addFilepattern("file.txt").call();
			RevCommit commit2 = git.commit().setMessage("create file").call();

			BlameCommand command = new BlameCommand(db);
			command.setFilePath("file.txt");
			BlameResult lines = command.call();
			assertEquals(3, lines.getResultContents().size());

			assertEquals(commit1, lines.getSourceCommit(0));
			assertEquals(0, lines.getSourceLine(0));

			assertEquals(commit1, lines.getSourceCommit(1));
			assertEquals(1, lines.getSourceLine(1));

			assertEquals(commit2, lines.getSourceCommit(2));
			assertEquals(2, lines.getSourceLine(2));
		}
	}

	@Test
	public void testRename() throws Exception {
		testRename("file1.txt", "file2.txt");
	}

	@Test
	public void testRenameInSubDir() throws Exception {
		testRename("subdir/file1.txt", "subdir/file2.txt");
	}

	@Test
	public void testMoveToOtherDir() throws Exception {
		testRename("subdir/file1.txt", "otherdir/file1.txt");
	}

	private void testRename(String sourcePath, String destPath)
			throws Exception {
		try (Git git = new Git(db)) {
			String[] content1 = new String[] { "a", "b", "c" };
			writeTrashFile(sourcePath, join(content1));
			git.add().addFilepattern(sourcePath).call();
			RevCommit commit1 = git.commit().setMessage("create file").call();

			writeTrashFile(destPath, join(content1));
			git.add().addFilepattern(destPath).call();
			git.rm().addFilepattern(sourcePath).call();
			git.commit().setMessage("moving file").call();

			String[] content2 = new String[] { "a", "b", "c2" };
			writeTrashFile(destPath, join(content2));
			git.add().addFilepattern(destPath).call();
			RevCommit commit3 = git.commit().setMessage("editing file").call();

			BlameCommand command = new BlameCommand(db);
			command.setFollowFileRenames(true);
			command.setFilePath(destPath);
			BlameResult lines = command.call();

			assertEquals(commit1, lines.getSourceCommit(0));
			assertEquals(0, lines.getSourceLine(0));
			assertEquals(sourcePath, lines.getSourcePath(0));

			assertEquals(commit1, lines.getSourceCommit(1));
			assertEquals(1, lines.getSourceLine(1));
			assertEquals(sourcePath, lines.getSourcePath(1));

			assertEquals(commit3, lines.getSourceCommit(2));
			assertEquals(2, lines.getSourceLine(2));
			assertEquals(destPath, lines.getSourcePath(2));
		}
	}

	@Test
	public void testTwoRenames() throws Exception {
		try (Git git = new Git(db)) {
			// Commit 1: Add file.txt
			String[] content1 = new String[] { "a" };
			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			RevCommit commit1 = git.commit().setMessage("create file").call();

			// Commit 2: Rename to file1.txt
			writeTrashFile("file1.txt", join(content1));
			git.add().addFilepattern("file1.txt").call();
			git.rm().addFilepattern("file.txt").call();
			git.commit().setMessage("moving file").call();

			// Commit 3: Edit file1.txt
			String[] content2 = new String[] { "a", "b" };
			writeTrashFile("file1.txt", join(content2));
			git.add().addFilepattern("file1.txt").call();
			RevCommit commit3 = git.commit().setMessage("editing file").call();

			// Commit 4: Rename to file2.txt
			writeTrashFile("file2.txt", join(content2));
			git.add().addFilepattern("file2.txt").call();
			git.rm().addFilepattern("file1.txt").call();
			git.commit().setMessage("moving file again").call();

			BlameCommand command = new BlameCommand(db);
			command.setFollowFileRenames(true);
			command.setFilePath("file2.txt");
			BlameResult lines = command.call();

			assertEquals(commit1, lines.getSourceCommit(0));
			assertEquals(0, lines.getSourceLine(0));
			assertEquals("file.txt", lines.getSourcePath(0));

			assertEquals(commit3, lines.getSourceCommit(1));
			assertEquals(1, lines.getSourceLine(1));
			assertEquals("file1.txt", lines.getSourcePath(1));
		}
	}

	@Test
	public void testDeleteTrailingLines() throws Exception {
		try (Git git = new Git(db)) {
			String[] content1 = new String[] { "a", "b", "c", "d" };
			String[] content2 = new String[] { "a", "b" };

			writeTrashFile("file.txt", join(content2));
			git.add().addFilepattern("file.txt").call();
			RevCommit commit1 = git.commit().setMessage("create file").call();

			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			git.commit().setMessage("edit file").call();

			writeTrashFile("file.txt", join(content2));
			git.add().addFilepattern("file.txt").call();
			git.commit().setMessage("edit file").call();

			BlameCommand command = new BlameCommand(db);

			command.setFilePath("file.txt");
			BlameResult lines = command.call();
			assertEquals(content2.length, lines.getResultContents().size());

			assertEquals(commit1, lines.getSourceCommit(0));
			assertEquals(commit1, lines.getSourceCommit(1));

			assertEquals(0, lines.getSourceLine(0));
			assertEquals(1, lines.getSourceLine(1));
		}
	}

	@Test
	public void testDeleteMiddleLines() throws Exception {
		try (Git git = new Git(db)) {
			String[] content1 = new String[] { "a", "b", "c", "d", "e" };
			String[] content2 = new String[] { "a", "c", "e" };

			writeTrashFile("file.txt", join(content2));
			git.add().addFilepattern("file.txt").call();
			RevCommit commit1 = git.commit().setMessage("edit file").call();

			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			git.commit().setMessage("edit file").call();

			writeTrashFile("file.txt", join(content2));
			git.add().addFilepattern("file.txt").call();
			git.commit().setMessage("edit file").call();

			BlameCommand command = new BlameCommand(db);

			command.setFilePath("file.txt");
			BlameResult lines = command.call();
			assertEquals(content2.length, lines.getResultContents().size());

			assertEquals(commit1, lines.getSourceCommit(0));
			assertEquals(0, lines.getSourceLine(0));

			assertEquals(commit1, lines.getSourceCommit(1));
			assertEquals(1, lines.getSourceLine(1));

			assertEquals(commit1, lines.getSourceCommit(2));
			assertEquals(2, lines.getSourceLine(2));
		}
	}

	@Test
	public void testEditAllLines() throws Exception {
		try (Git git = new Git(db)) {
			String[] content1 = new String[] { "a", "1" };
			String[] content2 = new String[] { "b", "2" };

			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			git.commit().setMessage("edit file").call();

			writeTrashFile("file.txt", join(content2));
			git.add().addFilepattern("file.txt").call();
			RevCommit commit2 = git.commit().setMessage("create file").call();

			BlameCommand command = new BlameCommand(db);

			command.setFilePath("file.txt");
			BlameResult lines = command.call();
			assertEquals(content2.length, lines.getResultContents().size());
			assertEquals(commit2, lines.getSourceCommit(0));
			assertEquals(commit2, lines.getSourceCommit(1));
		}
	}

	@Test
	public void testMiddleClearAllLines() throws Exception {
		try (Git git = new Git(db)) {
			String[] content1 = new String[] { "a", "b", "c" };

			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			git.commit().setMessage("edit file").call();

			writeTrashFile("file.txt", "");
			git.add().addFilepattern("file.txt").call();
			git.commit().setMessage("create file").call();

			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			RevCommit commit3 = git.commit().setMessage("edit file").call();

			BlameCommand command = new BlameCommand(db);

			command.setFilePath("file.txt");
			BlameResult lines = command.call();
			assertEquals(content1.length, lines.getResultContents().size());
			assertEquals(commit3, lines.getSourceCommit(0));
			assertEquals(commit3, lines.getSourceCommit(1));
			assertEquals(commit3, lines.getSourceCommit(2));
		}
	}

	@Test
	public void testCoreAutoCrlf1() throws Exception {
		testCoreAutoCrlf(AutoCRLF.INPUT, AutoCRLF.FALSE);
	}

	@Test
	public void testCoreAutoCrlf2() throws Exception {
		testCoreAutoCrlf(AutoCRLF.FALSE, AutoCRLF.FALSE);
	}

	@Test
	public void testCoreAutoCrlf3() throws Exception {
		testCoreAutoCrlf(AutoCRLF.INPUT, AutoCRLF.INPUT);
	}

	@Test
	public void testCoreAutoCrlf4() throws Exception {
		testCoreAutoCrlf(AutoCRLF.FALSE, AutoCRLF.INPUT);
	}

	@Test
	public void testCoreAutoCrlf5() throws Exception {
		testCoreAutoCrlf(AutoCRLF.INPUT, AutoCRLF.TRUE);
	}

	private void testCoreAutoCrlf(AutoCRLF modeForCommitting,
			AutoCRLF modeForReset) throws Exception {
		try (Git git = new Git(db)) {
			FileBasedConfig config = db.getConfig();
			config.setEnum(ConfigConstants.CONFIG_CORE_SECTION, null,
					ConfigConstants.CONFIG_KEY_AUTOCRLF, modeForCommitting);
			config.save();

			String joinedCrlf = "a\r\nb\r\nc\r\n";
			File trashFile = writeTrashFile("file.txt", joinedCrlf);
			git.add().addFilepattern("file.txt").call();
			RevCommit commit = git.commit().setMessage("create file").call();

			// re-create file from the repo
			trashFile.delete();
			config.setEnum(ConfigConstants.CONFIG_CORE_SECTION, null,
					ConfigConstants.CONFIG_KEY_AUTOCRLF, modeForReset);
			config.save();
			git.reset().setMode(ResetType.HARD).call();

			BlameCommand command = new BlameCommand(db);
			command.setFilePath("file.txt");
			BlameResult lines = command.call();

			assertEquals(3, lines.getResultContents().size());
			assertEquals(commit, lines.getSourceCommit(0));
			assertEquals(commit, lines.getSourceCommit(1));
			assertEquals(commit, lines.getSourceCommit(2));
		}
	}

	@Test
	public void testConflictingMerge1() throws Exception {
		try (Git git = new Git(db)) {
			RevCommit base = commitFile("file.txt", join("0", "1", "2", "3", "4"),
					"master");

			git.checkout().setName("side").setCreateBranch(true)
					.setStartPoint(base).call();
			RevCommit side = commitFile("file.txt",
					join("0", "1 side", "2", "3 on side", "4"), "side");

			commitFile("file.txt", join("0", "1", "2"), "master");

			checkoutBranch("refs/heads/master");
			git.merge().include(side).call();

			// The merge results in a conflict, which we resolve using mostly the
			// side branch contents. Especially the "4" survives.
			RevCommit merge = commitFile("file.txt",
					join("0", "1 side", "2", "3 resolved", "4"), "master");

			BlameCommand command = new BlameCommand(db);
			command.setFilePath("file.txt");
			BlameResult lines = command.call();

			assertEquals(5, lines.getResultContents().size());
			assertEquals(base, lines.getSourceCommit(0));
			assertEquals(side, lines.getSourceCommit(1));
			assertEquals(base, lines.getSourceCommit(2));
			assertEquals(merge, lines.getSourceCommit(3));
			assertEquals(base, lines.getSourceCommit(4));
		}
	}

	// this test inverts the order of the master and side commit and is
	// otherwise identical to testConflictingMerge1
	@Test
	public void testConflictingMerge2() throws Exception {
		try (Git git = new Git(db)) {
			RevCommit base = commitFile("file.txt", join("0", "1", "2", "3", "4"),
					"master");

			commitFile("file.txt", join("0", "1", "2"), "master");

			git.checkout().setName("side").setCreateBranch(true)
					.setStartPoint(base).call();
			RevCommit side = commitFile("file.txt",
					join("0", "1 side", "2", "3 on side", "4"), "side");

			checkoutBranch("refs/heads/master");
			git.merge().include(side).call();

			// The merge results in a conflict, which we resolve using mostly the
			// side branch contents. Especially the "4" survives.
			RevCommit merge = commitFile("file.txt",
					join("0", "1 side", "2", "3 resolved", "4"), "master");

			BlameCommand command = new BlameCommand(db);
			command.setFilePath("file.txt");
			BlameResult lines = command.call();

			assertEquals(5, lines.getResultContents().size());
			assertEquals(base, lines.getSourceCommit(0));
			assertEquals(side, lines.getSourceCommit(1));
			assertEquals(base, lines.getSourceCommit(2));
			assertEquals(merge, lines.getSourceCommit(3));
			assertEquals(base, lines.getSourceCommit(4));
		}
	}

	@Test
	public void testUnresolvedMergeConflict() throws Exception {
		try (Git git = new Git(db)) {
			RevCommit base = commitFile("file.txt", "Origin\n", "master");

			RevCommit master = commitFile("file.txt",
					"Change on master branch\n", "master");

			git.checkout().setName("side").setCreateBranch(true)
					.setStartPoint(base).call();
			RevCommit side = commitFile("file.txt",
					"Conflicting change on side\n", "side");

			checkoutBranch("refs/heads/master");
			MergeResult result = git.merge().include(side).call();

			// The merge results in a conflict, which we do not resolve
			assertTrue("Expected a conflict",
					result.getConflicts().containsKey("file.txt"));

			BlameCommand command = new BlameCommand(db);
			command.setFilePath("file.txt");
			BlameResult lines = command.call();

			assertEquals(5, lines.getResultContents().size());
			assertNull(lines.getSourceCommit(0));
			assertEquals(master, lines.getSourceCommit(1));
			assertNull(lines.getSourceCommit(2));
			assertEquals(side, lines.getSourceCommit(3));
			assertNull(lines.getSourceCommit(4));
		}
	}

	@Test
	public void testWhitespaceMerge() throws Exception {
		try (Git git = new Git(db)) {
			RevCommit base = commitFile("file.txt", join("0", "1", "2"), "master");
			RevCommit side = commitFile("file.txt", join("0", "1", "   2 side  "),
					"side");

			checkoutBranch("refs/heads/master");
			git.merge().setFastForward(FastForwardMode.NO_FF).include(side).call();

			// change whitespace, so the merge content is not identical to side, but
			// is the same when ignoring whitespace
			writeTrashFile("file.txt", join("0", "1", "2 side"));
			RevCommit merge = git.commit().setAll(true).setMessage("merge")
					.setAmend(true)
					.call();

			BlameCommand command = new BlameCommand(db);
			command.setFilePath("file.txt")
					.setTextComparator(RawTextComparator.WS_IGNORE_ALL)
					.setStartCommit(merge.getId());
			BlameResult lines = command.call();

			assertEquals(3, lines.getResultContents().size());
			assertEquals(base, lines.getSourceCommit(0));
			assertEquals(base, lines.getSourceCommit(1));
			assertEquals(side, lines.getSourceCommit(2));
		}
	}

	@Test
	public void testBlameWithNulByteInHistory() throws Exception {
		try (Git git = new Git(db)) {
			String[] content1 = { "First line", "Another line" };
			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			RevCommit c1 = git.commit().setMessage("create file").call();

			String[] content2 = { "First line", "Second line with NUL >\000<",
					"Another line" };
			assertTrue("Content should contain a NUL byte",
					content2[1].indexOf(0) > 0);
			writeTrashFile("file.txt", join(content2));
			git.add().addFilepattern("file.txt").call();
			git.commit().setMessage("add line with NUL").call();

			String[] content3 = { "First line", "Second line with NUL >\000<",
					"Third line" };
			writeTrashFile("file.txt", join(content3));
			git.add().addFilepattern("file.txt").call();
			RevCommit c3 = git.commit().setMessage("change third line").call();

			String[] content4 = { "First line", "Second line with NUL >\\000<",
					"Third line" };
			assertTrue("Content should not contain a NUL byte",
					content4[1].indexOf(0) < 0);
			writeTrashFile("file.txt", join(content4));
			git.add().addFilepattern("file.txt").call();
			RevCommit c4 = git.commit().setMessage("fix NUL line").call();

			BlameResult lines = git.blame().setFilePath("file.txt").call();
			assertEquals(3, lines.getResultContents().size());
			assertEquals(c1, lines.getSourceCommit(0));
			assertEquals(c4, lines.getSourceCommit(1));
			assertEquals(c3, lines.getSourceCommit(2));
		}
	}

	@Test
	public void testBlameWithNulByteInTopRevision() throws Exception {
		try (Git git = new Git(db)) {
			String[] content1 = { "First line", "Another line" };
			writeTrashFile("file.txt", join(content1));
			git.add().addFilepattern("file.txt").call();
			RevCommit c1 = git.commit().setMessage("create file").call();

			String[] content2 = { "First line", "Second line with NUL >\000<",
					"Another line" };
			assertTrue("Content should contain a NUL byte",
					content2[1].indexOf(0) > 0);
			writeTrashFile("file.txt", join(content2));
			git.add().addFilepattern("file.txt").call();
			RevCommit c2 = git.commit().setMessage("add line with NUL").call();

			String[] content3 = { "First line", "Second line with NUL >\000<",
					"Third line" };
			writeTrashFile("file.txt", join(content3));
			git.add().addFilepattern("file.txt").call();
			RevCommit c3 = git.commit().setMessage("change third line").call();

			BlameResult lines = git.blame().setFilePath("file.txt").call();
			assertEquals(3, lines.getResultContents().size());
			assertEquals(c1, lines.getSourceCommit(0));
			assertEquals(c2, lines.getSourceCommit(1));
			assertEquals(c3, lines.getSourceCommit(2));
		}
	}

	private static final String DEFAULT_FILE = ".git-blame-ignore-revs";

	private static final String IGNORE_FILE = "ignore-revs";

	/**
	 * Creates a file with lines "a", "b" and "c", then two commits that
	 * re-indent "b" and "c". Ignoring a re-indenting commit blames its line on
	 * the first commit.
	 */
	private static RevCommit[] abcHistory(Repository repo) throws Exception {
		try (TestRepository<Repository> tr = new TestRepository<>(repo)) {
			// Keep repo open after tr closes it.
			repo.incrementOpen();
			RevCommit c1 = tr.commit().add("file.txt", "a\nb\nc\n").create();
			RevCommit c2 = tr.commit().parent(c1).add("file.txt", "a\n  b\nc\n")
					.create();
			RevCommit c3 = tr.commit().parent(c2)
					.add("file.txt", "a\n  b\n  c\n").create();
			return new RevCommit[] { c1, c2, c3 };
		}
	}

	private static BlameResult blame(Repository repo, RevCommit start)
			throws Exception {
		return new BlameCommand(repo).setFilePath("file.txt")
				.setStartCommit(start).call();
	}

	private static void assertSources(BlameResult result,
			RevCommit... expected) {
		assertEquals(expected.length, result.getResultContents().size());
		for (int i = 0; i < expected.length; i++) {
			assertEquals("line " + i, expected[i], result.getSourceCommit(i));
		}
	}

	private void setIgnoreRevsFiles(Repository repo, String... values)
			throws Exception {
		StoredConfig config = repo.getConfig();
		config.setStringList("blame", null, "ignoreRevsFile",
				Arrays.asList(values));
		config.save();
	}

	@Test
	public void testIgnoreRevsFile() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile(IGNORE_FILE, "# reformatting commits\r\n" //
				+ "\r\n" //
				+ "\r" + c[1].name() + "\r \n" //
				+ " \t" + c[2].name().toUpperCase(Locale.ROOT) + " # why\r\n" //
				+ "1111111111111111111111111111111111111111#unknown\r\n");
		setIgnoreRevsFiles(db, IGNORE_FILE);
		assertSources(blame(db, c[2]), c[0], c[0], c[0]);
	}

	@Test
	public void testIgnoreRevsFileMissing() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile(IGNORE_FILE, c[1].name() + '\n');
		setIgnoreRevsFiles(db, "missing", IGNORE_FILE);
		InvalidConfigurationException e = assertThrows(
				InvalidConfigurationException.class, () -> blame(db, c[2]));
		assertEquals(
				MessageFormat.format(JGitText.get().cannotReadIgnoreRevsFile,
						new File(db.getWorkTree(), "missing")),
				e.getMessage());
	}

	@Test
	public void testIgnoreRevsFileBadLine() throws Exception {
		RevCommit[] c = abcHistory(db);
		String id = c[1].name();
		setIgnoreRevsFiles(db, ":(optional)" + IGNORE_FILE);
		for (String bad : List.of(c[1].abbreviate(7).name(), id + '0',
				id.substring(1) + 'g', id + ' ' + id)) {
			writeTrashFile(IGNORE_FILE, id + "\n# comment\n" + bad + '\n');
			InvalidConfigurationException e = assertThrows(
					InvalidConfigurationException.class, () -> blame(db, c[2]));
			assertEquals(MessageFormat.format(JGitText.get().badIgnoreRevsLine,
					new File(db.getWorkTree(), IGNORE_FILE),
					Integer.toString(3), bad), e.getMessage());
		}
	}

	@Test
	public void testIgnoreRevsDefaultFile() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile(DEFAULT_FILE, c[1].name() + '\n');
		assertSources(blame(db, c[2]), c[0], c[0], c[2]);
		writeTrashFile(IGNORE_FILE, c[2].name() + '\n');
		setIgnoreRevsFiles(db, IGNORE_FILE);
		assertSources(blame(db, c[2]), c[0], c[0], c[0]);
		setIgnoreRevsFiles(db, "", IGNORE_FILE);
		assertSources(blame(db, c[2]), c[0], c[1], c[0]);
	}

	@Test
	public void testIgnoreRevsDefaultFileIsDirectory() throws Exception {
		RevCommit[] c = abcHistory(db);
		FileUtils.mkdir(new File(db.getWorkTree(), DEFAULT_FILE));
		assertSources(blame(db, c[2]), c[0], c[1], c[2]);
	}

	@Test
	public void testIgnoreRevsDefaultFileIsSymlink() throws Exception {
		assumeTrue(FS.DETECTED.supportsSymlinks());
		RevCommit[] c = abcHistory(db);
		writeTrashFile(IGNORE_FILE, c[1].name() + '\n');
		FileUtils.createSymLink(new File(db.getWorkTree(), DEFAULT_FILE),
				IGNORE_FILE);
		assertSources(blame(db, c[2]), c[0], c[1], c[2]);
	}

	@Test
	public void testIgnoreRevsFileParsedEmptyValue() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile("one", c[1].name() + '\n');
		writeTrashFile("two", c[2].name() + '\n');
		write(db.getConfig().getFile(),
				"[blame]\n\tignoreRevsFile = one\n\tignoreRevsFile =\n"
						+ "\tignoreRevsFile = two\n");
		db.getConfig().load();
		assertSources(blame(db, c[2]), c[0], c[1], c[0]);
	}

	@Test
	public void testIgnoreRevsFileNoValue() throws Exception {
		RevCommit[] c = abcHistory(db);
		write(db.getConfig().getFile(), "[blame]\n\tignoreRevsFile\n");
		db.getConfig().load();
		assertThrows(InvalidConfigurationException.class,
				() -> blame(db, c[2]));
	}

	@Test
	public void testIgnoreRevsFileMultipleFiles() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile("one", c[1].name() + '\n');
		File two = writeTrashFile("two", c[2].name());
		setIgnoreRevsFiles(db, "one", two.getAbsolutePath());
		assertSources(blame(db, c[2]), c[0], c[0], c[0]);
	}

	@Test
	public void testIgnoreRevsFileInMemoryRepository() throws Exception {
		try (InMemoryRepository repo = new InMemoryRepository(
				new DfsRepositoryDescription("test"))) {
			assertNull(repo.getFS());
			RevCommit[] c = abcHistory(repo);
			File file = new File(createTempDirectory("ignore"), IGNORE_FILE);
			write(file, c[1].name() + '\n');
			setIgnoreRevsFiles(repo, file.getAbsolutePath());
			// Without a local file system no files are read.
			assertSources(blame(repo, c[2]), c[0], c[1], c[2]);
		}
	}

	@Test
	public void testIgnoreRevsFileOptionalAndEmpty() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile("one", c[1].name() + '\n');
		writeTrashFile("two", c[2].name() + '\n');
		setIgnoreRevsFiles(db, "missing", "", ":(optional)one", ":(optional)",
				":(optional)missing", "two");
		assertSources(blame(db, c[2]), c[0], c[0], c[0]);
	}

	@Test
	public void testIgnoreRevsFileInHomeDirectory() throws Exception {
		RevCommit[] c = abcHistory(db);
		write(new File(db.getFS().userHome(), "ignore-revs"),
				c[1].name() + '\n');
		setIgnoreRevsFiles(db, ":(optional)~/ignore-revs");
		assertSources(blame(db, c[2]), c[0], c[0], c[2]);
	}

	@Test
	public void testIgnoreRevsFileInBareRepository() throws Exception {
		try (Repository bare = createBareRepository()) {
			RevCommit[] c = abcHistory(bare);
			File file = new File(createTempDirectory("ignore"), IGNORE_FILE);
			write(file, c[1].name() + '\n');
			setIgnoreRevsFiles(bare, IGNORE_FILE, file.getAbsolutePath());
			assertSources(blame(bare, c[2]), c[0], c[0], c[2]);
		}
	}

	@Test
	public void testIgnoreRevsFileRelativeWorkTree() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile(IGNORE_FILE, c[1].name() + '\n');
		setIgnoreRevsFiles(db, IGNORE_FILE);
		Path current = new File("").getAbsoluteFile().toPath();
		Path absolute = db.getWorkTree().getAbsoluteFile().toPath();
		// On Windows they can be on different drives.
		assumeTrue(current.getRoot().equals(absolute.getRoot()));
		File workTree = current.relativize(absolute).toFile();
		try (Repository repo = new FileRepositoryBuilder()
				.setGitDir(db.getDirectory()).setWorkTree(workTree).build()) {
			assertSources(blame(repo, c[2]), c[0], c[0], c[2]);
		}
	}

	@Test
	public void testIgnoreRevsFileReverse() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile(IGNORE_FILE, c[1].name() + '\n');
		setIgnoreRevsFiles(db, IGNORE_FILE);
		BlameResult result = new BlameCommand(db).setFilePath("file.txt")
				.reverse(c[0], c[2]).call();
		// Blames the commits that removed the lines, even if ignored.
		assertSources(result, null, c[1], c[2]);
	}

	@Test
	public void testIgnoreRevsFileCombinedWithSetIgnoreRevs() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile(IGNORE_FILE, c[1].name() + '\n');
		setIgnoreRevsFiles(db, IGNORE_FILE);
		BlameResult result = new BlameCommand(db).setFilePath("file.txt")
				.setStartCommit(c[2]).setIgnoreRevs(List.of(c[2])).call();
		assertSources(result, c[0], c[0], c[0]);
	}

	@Test
	public void testIgnoreRevsFileNotUsed() throws Exception {
		RevCommit[] c = abcHistory(db);
		writeTrashFile(DEFAULT_FILE, c[1].name() + '\n');
		setIgnoreRevsFiles(db, "missing");
		BlameResult result = new BlameCommand(db).setFilePath("file.txt")
				.setStartCommit(c[2]).setIgnoreRevs(List.of(c[2]))
				.setUseIgnoreRevsFile(false).call();
		assertSources(result, c[0], c[1], c[0]);
	}
}
