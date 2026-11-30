/*
 * Copyright (C) 2026, Yuexin Chen <yuexinchen@tencent.com> and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * AI Disclosure: This file was largely AI-generated. The AI-generated
 * portions are made available under CC0-1.0 and not subject to the
 * project's licence. The human contributor has reviewed and verified
 * that the code is correct.
 *
 * SPDX-License-Identifier: BSD-3-Clause AND CC0-1.0
 * Assisted-by: Tencent With (Claude-5.5-Opus)
 * Assisted-by: Tencent With (Hy4)
 */

package org.eclipse.jgit.diff;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.jgit.attributes.Attribute;
import org.eclipse.jgit.diff.DiffConfig.RenameAlgorithm;
import org.eclipse.jgit.lib.AbbreviatedObjectId;
import org.eclipse.jgit.lib.Config;
import org.eclipse.jgit.lib.ConfigConstants;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.util.io.NullOutputStream;
import org.junit.Before;
import org.junit.Test;

public class BasenameRenameDetectorTest extends AbstractRenameDetectionTestCase {

	private RenameDetector rd;

	@Override
	@Before
	public void setUp() throws Exception {
		super.setUp();
		rd = new RenameDetector(db);
		rd.setRenameAlgorithm(RenameAlgorithm.BASENAME);
		// Same default as C Git, to compare with "git diff -M".
		rd.setRenameScore(50);
	}

	@Test
	public void testConfig() throws Exception {
		Config c = new Config();
		DiffConfig cfg = c.get(DiffConfig.KEY);
		assertEquals(RenameAlgorithm.MATRIX, cfg.getRenameAlgorithm());
		assertEquals(400, cfg.getRenameLimit());
		try (ObjectReader reader = db.newObjectReader()) {
			assertEquals(60, new RenameDetector(reader, cfg).getRenameScore());
		}

		// Defaults are the same as C Git's.
		c.setString(ConfigConstants.CONFIG_DIFF_SECTION, null,
				ConfigConstants.CONFIG_KEY_RENAME_ALGORITHM, "basename");
		cfg = c.get(DiffConfig.KEY);
		assertEquals(RenameAlgorithm.BASENAME, cfg.getRenameAlgorithm());
		assertEquals(1000, cfg.getRenameLimit());
		try (ObjectReader reader = db.newObjectReader()) {
			RenameDetector detector = new RenameDetector(reader, cfg);
			assertEquals(RenameAlgorithm.BASENAME,
					detector.getRenameAlgorithm());
			assertEquals(50, detector.getRenameScore());
			assertEquals(1000, detector.getRenameLimit());
		}

		c.setInt(ConfigConstants.CONFIG_DIFF_SECTION, null,
				ConfigConstants.CONFIG_KEY_RENAMELIMIT, 7);
		assertEquals(7, c.get(DiffConfig.KEY).getRenameLimit());
	}

	@Test
	public void testExactRename_BasenameBreaksTie() throws Exception {
		ObjectId foo = blob("foo");

		DiffEntry a = DiffEntry.delete("src/a/X", foo);
		DiffEntry b = DiffEntry.delete("src/b/Y", foo);
		DiffEntry c = DiffEntry.add("dst/Y", foo);

		rd.add(a);
		rd.add(b);
		rd.add(c);

		List<DiffEntry> entries = rd.compute();
		assertEquals(2, entries.size());
		assertRename(b, c, 100, entries.get(0));
		assertSame(a, entries.get(1));
	}

	/**
	 * Same scenario and expectations as {@code git diff --raw -M} and
	 * {@code git diff --raw -C} of C Git.
	 */
	@Test
	public void testMatchesCGit() throws Exception {
		List<DiffEntry> changes = cgitScenario();
		DiffEntry delFoo = changes.get(0);
		DiffEntry delScore = changes.get(1);
		DiffEntry delCrlf = changes.get(2);
		DiffEntry modMod = changes.get(3);
		DiffEntry addFoo = changes.get(4);
		DiffEntry addBar = changes.get(5);
		DiffEntry addScore = changes.get(6);
		DiffEntry addCrlf = changes.get(7);
		DiffEntry addModCopy = changes.get(8);
		DiffEntry addSameCopy = changes.get(9);

		// git diff -M
		rd.addAll(changes);
		List<DiffEntry> entries = rd.compute();
		assertEquals(7, entries.size());
		assertSame(addBar, entries.get(0));
		assertRename(delFoo, addFoo, 89, entries.get(1));
		assertRename(delCrlf, addCrlf, 87, entries.get(2));
		assertSame(addModCopy, entries.get(3));
		assertSame(addSameCopy, entries.get(4));
		assertRename(delScore, addScore, 80, entries.get(5));
		assertSame(modMod, entries.get(6));

		// git diff -C: no basename hint, and a source can be used twice
		rd.reset();
		rd.setDetectCopies(true);
		rd.addAll(changes);
		entries = rd.compute();
		assertEquals(7, entries.size());
		assertRename(delFoo, addBar, 94, entries.get(0));
		assertCopy(delScore, addFoo, 89, entries.get(1));
		assertRename(delCrlf, addCrlf, 87, entries.get(2));
		assertCopy(modMod, addModCopy, 96, entries.get(3));
		assertSame(addSameCopy, entries.get(4));
		assertRename(delScore, addScore, 80, entries.get(5));
		assertSame(modMod, entries.get(6));
	}

	@Test
	public void testBasenameNotUsedWhenBreakingModifies() throws Exception {
		List<DiffEntry> changes = cgitScenario();
		DiffEntry delFoo = changes.get(0);
		DiffEntry addBar = changes.get(5);

		rd.setBreakScore(50);
		rd.addAll(changes);
		List<DiffEntry> entries = rd.compute();
		assertRename(delFoo, addBar, 94, entries.get(0));
	}

	@Test
	public void testRenameLimit() throws Exception {
		ObjectId foo = blob("foo\nbar\nbaz\nblah\n");
		ObjectId bar = blob("foo\nbar\nbaz\nblah\nboo\n");
		ObjectId baz = blob("a\nb\nc\n");
		ObjectId qux = blob("a\nb\nc\nd\n");

		DiffEntry a = DiffEntry.add("src/A1", foo);
		DiffEntry b = DiffEntry.add("src/B1", baz);
		DiffEntry c = DiffEntry.delete("src/C2", bar);
		DiffEntry d = DiffEntry.delete("src/D2", qux);

		rd.setRenameLimit(1);
		rd.add(a);
		rd.add(b);
		rd.add(c);
		rd.add(d);

		assertTrue(rd.isOverRenameLimit());
		List<DiffEntry> entries = rd.compute();
		assertTrue(rd.isOverRenameLimit());
		assertEquals(2, rd.getNeededRenameLimit());
		assertEquals(4, entries.size());

		// 2 sources x 2 destinations fit in a 2 x 2 matrix.
		rd = new RenameDetector(db);
		rd.setRenameAlgorithm(RenameAlgorithm.BASENAME);
		rd.setRenameScore(50);
		rd.setRenameLimit(2);
		rd.add(a);
		rd.add(b);
		rd.add(c);
		rd.add(d);
		assertFalse(rd.isOverRenameLimit());
		entries = rd.compute();
		assertFalse(rd.isOverRenameLimit());
		assertEquals(2, entries.size());
		assertRename(c, a, 80, entries.get(0));
		assertRename(d, b, 75, entries.get(1));
		assertEquals(0, rd.getNeededRenameLimit());
	}

	@Test
	public void testScoringInBlocksGivesSameResult() throws Exception {
		List<DiffEntry> deleted = new ArrayList<>();
		List<DiffEntry> added = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			// Files share half of their lines, so that each destination has
			// many candidates and keeping the best ones matters.
			String shared = lines("shared %d", 10);
			String own = lines("file " + i + " line %d", 10);
			deleted.add(DiffEntry.delete("old/s" + i + ".txt",
					blob(shared + own)));
			added.add(DiffEntry.add("new/d" + i + ".txt",
					blob(shared + own.replace("line 1\n", "edit\n"))));
		}

		List<String> unbounded = detectInBlocks(deleted, added,
				Long.MAX_VALUE);
		assertEquals(20, unbounded.size());
		// A budget of one byte puts every source in its own block.
		assertEquals(unbounded, detectInBlocks(deleted, added, 1));
	}

	@Test
	public void testDiffAttributeOverridesContent() throws Exception {
		ObjectId text = blob("foo\nbar\nbaz\nblah\n");
		ObjectId textChanged = blob("foo\nbar\nbaz\nblarg\n");
		ObjectId binary = blob("a\nb\nc\n\0\0\0\0d\n");
		ObjectId binaryChanged = blob("a\nb\nc\n\0\0\0d\n");

		rd.setSkipContentRenamesForBinaryFiles(true);

		// "-diff" (or "binary") makes text content binary.
		DiffEntry a = DiffEntry.add(PATH_A, textChanged);
		DiffEntry q = DiffEntry.delete(PATH_Q, text);
		q.diffAttribute = new Attribute(Constants.ATTR_DIFF,
				Attribute.State.UNSET);
		rd.add(a);
		rd.add(q);
		List<DiffEntry> entries = rd.compute();
		assertEquals(2, entries.size());
		assertSame(a, entries.get(0));
		assertSame(q, entries.get(1));

		// "diff" makes binary content text.
		rd.reset();
		DiffEntry b = DiffEntry.add(PATH_B, binaryChanged);
		DiffEntry h = DiffEntry.delete(PATH_H, binary);
		b.diffAttribute = new Attribute(Constants.ATTR_DIFF,
				Attribute.State.SET);
		h.diffAttribute = b.diffAttribute;
		rd.add(b);
		rd.add(h);
		entries = rd.compute();
		assertEquals(1, entries.size());
		assertRename(h, b, 91, entries.get(0));
	}

	private List<String> detectInBlocks(List<DiffEntry> deleted,
			List<DiffEntry> added, long budget) throws Exception {
		try (ObjectReader reader = db.newObjectReader()) {
			ContentSource cs = ContentSource.create(reader);
			BasenameRenameDetector d = new BasenameRenameDetector(
					new ContentSource.Pair(cs, cs), deleted,
					Collections.emptyList(), added);
			d.setIndexCacheBudget(budget);
			d.compute(NullProgressMonitor.INSTANCE);

			List<String> result = new ArrayList<>();
			for (DiffEntry e : d.getMatches()) {
				result.add(e.getChangeType() + " " + e.getOldPath() + " "
						+ e.getNewPath() + " " + e.getScore());
			}
			return result;
		}
	}

	@Test
	public void testNegativeRenameLimitOnlyFindsExactRenames()
			throws Exception {
		ObjectId foo = blob("foo\nbar\nbaz\nblah\n");
		ObjectId bar = blob("foo\nbar\nbaz\nblah\nboo\n");

		DiffEntry a = DiffEntry.add(PATH_A, foo);
		DiffEntry q = DiffEntry.delete(PATH_Q, bar);

		rd.setRenameLimit(-1);
		rd.add(a);
		rd.add(q);

		List<DiffEntry> entries = rd.compute();
		assertEquals(2, entries.size());
		assertSame(a, entries.get(0));
		assertSame(q, entries.get(1));
	}

	@Test
	public void testDiffFormatterDetectsCopies() throws Exception {
		Config cfg = db.getConfig();
		cfg.setString(ConfigConstants.CONFIG_DIFF_SECTION, null,
				ConfigConstants.CONFIG_KEY_RENAMES, "copies");
		cfg.setString(ConfigConstants.CONFIG_DIFF_SECTION, null,
				ConfigConstants.CONFIG_KEY_RENAME_ALGORITHM, "basename");

		RevCommit c1 = testDb.commit().add("a.txt", lines("line %d", 30))
				.create();
		RevCommit c2 = testDb.commit().parent(c1)
				.add("a.txt", lines("line %d", 31))
				.add("b.txt", lines("line %d", 31)).create();

		try (DiffFormatter df = new DiffFormatter(
				NullOutputStream.INSTANCE)) {
			df.setRepository(db);
			assertTrue(df.getRenameDetector().isDetectCopies());

			List<DiffEntry> entries = df.scan(c1.getTree(), c2.getTree());
			assertEquals(2, entries.size());
			assertEquals(DiffEntry.ChangeType.MODIFY,
					entries.get(0).getChangeType());
			assertEquals(DiffEntry.ChangeType.COPY,
					entries.get(1).getChangeType());
			assertEquals("a.txt", entries.get(1).getOldPath());
			assertEquals("b.txt", entries.get(1).getNewPath());
			assertEquals(96, entries.get(1).getScore());
		}
	}

	private List<DiffEntry> cgitScenario() throws Exception {
		String twenty = lines("line %d", 20);
		ObjectId foo = blob(twenty);
		ObjectId fooChanged = blob(twenty.replace("line 1\n", "other 1\n")
				.replace("line 2\n", "other 2\n"));
		ObjectId bar = blob(twenty.replace("line 1\n", "other 1\n"));
		ObjectId score = blob(twenty.replace("line 5\n", "changed 5\n")
				.replace("line 10\n", "changed 10\n")
				.replace("line 15\n", "changed 15\n"));
		ObjectId crlf = blob(lines("line %d", 10));
		ObjectId crlfChanged = blob(lines("line %d\r", 10));
		ObjectId mod = blob(lines("line %d", 30));
		ObjectId modChanged = blob(lines("line %d", 31));
		ObjectId same = blob(lines("data %d", 30));

		DiffEntry modify = DiffEntry.modify("src/mod.txt");
		modify.oldId = AbbreviatedObjectId.fromObjectId(mod);
		modify.newId = AbbreviatedObjectId.fromObjectId(modChanged);

		return List.of(DiffEntry.delete("src/Foo.java", foo),
				DiffEntry.delete("src/score.txt", foo),
				DiffEntry.delete("src/crlf.txt", crlf),
				modify,
				DiffEntry.add("dst/Foo.java", fooChanged),
				DiffEntry.add("dst/Bar.java", bar),
				DiffEntry.add("dst/score.txt", score),
				DiffEntry.add("dst/crlf.txt", crlfChanged),
				DiffEntry.add("dst/mod-copy.txt", modChanged),
				DiffEntry.add("dst/same-copy.txt", same));
	}

	private static String lines(String format, int n) {
		StringBuilder b = new StringBuilder();
		for (int i = 1; i <= n; i++)
			b.append(String.format(format, Integer.valueOf(i))).append('\n');
		return b.toString();
	}
}
