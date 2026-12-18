/*
 * Copyright (c) 2026 Qualcomm Technologies, Inc. and/or its subsidiaries and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.merge;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheBuilder;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.internal.storage.dfs.DfsRepositoryDescription;
import org.eclipse.jgit.internal.storage.dfs.InMemoryRepository;
import org.eclipse.jgit.junit.TestRepository;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.TreeFormatter;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class ResolveMergerCheckOnlyTest {
	private static final MergeStrategy[] STRATEGIES = {
			MergeStrategy.RECURSIVE, MergeStrategy.RESOLVE };

	private static final String[] NAMES = { "a", "a.c", "b", "c.bin" };

	private InMemoryRepository repo;

	private ObjectInserter ins;

	@Before
	public void setUp() {
		repo = new InMemoryRepository(new DfsRepositoryDescription("test"));
		ins = repo.newObjectInserter();
	}

	@After
	public void tearDown() {
		ins.close();
		repo.close();
	}

	@Test
	public void sameResultAsFullMerge() throws Exception {
		int conflicts = 0;
		int clean = 0;
		for (int i = 0; i < 1000; i++) {
			// A new repository per merge keeps the number of packs small.
			tearDown();
			setUp();
			Random random = new Random(i);
			Map<String, Entry> base = randomTree(random);
			ObjectId baseTree = write(base);
			ObjectId ours = write(mutate(random, base));
			ObjectId theirs = write(mutate(random, base));
			for (MergeStrategy strategy : STRATEGIES) {
				String full = outcome(merger(strategy, false, baseTree), ours,
						theirs);
				String checked = outcome(merger(strategy, true, baseTree),
						ours, theirs);
				String message = "seed " + i + ", " + strategy.getName()
						+ ": full merge " + full + ", check-only " + checked;
				if (full.equals("true")) {
					assertEquals(message, "true", checked);
					clean++;
				} else {
					// Where the full merge throws, check-only may stop at an
					// earlier conflict.
					assertNotEquals(message, "true", checked);
					conflicts++;
				}
			}
		}
		// Both outcomes must be well represented, or the comparison proves
		// little.
		assertTrue(conflicts > 300);
		assertTrue(clean > 300);
	}

	@Test
	public void skipsPathsChangedOnOneSide() throws Exception {
		// Base and ours point to a tree that does not exist, which a merge
		// reading it fails on. Only theirs changed it, so nothing below it can
		// conflict.
		ObjectId missing = ObjectId
				.fromString("0123456789abcdef0123456789abcdef01234567");
		ObjectId changed = write(tree("x", "theirs\n"));
		ObjectId base = treeWith(missing, "f", "1\n2\n3\n4\n5\n");
		ObjectId ours = treeWith(missing, "f", "1\nours\n3\n4\n5\n");
		ObjectId theirs = treeWith(changed, "f", "1\n2\n3\n4\ntheirs\n");
		ObjectId conflicting = treeWith(changed, "f", "1\ntheirs\n3\n4\n5\n");

		for (MergeStrategy strategy : STRATEGIES) {
			assertTrue(merger(strategy, true, base).merge(ours, theirs));
			assertFalse(
					merger(strategy, true, base).merge(ours, conflicting));
		}
	}

	@Test
	public void stopsAtFirstConflictWithoutResultTree() throws Exception {
		ObjectId base = write(tree("a", "1\n", "b", "1\n", "c", "1\n"));
		ObjectId ours = write(tree("a", "ours\n", "b", "ours\n", "c", "1\n"));
		ObjectId theirs = write(
				tree("a", "theirs\n", "b", "theirs\n", "c", "theirs\n"));
		ObjectId clean = write(tree("a", "1\n", "b", "1\n", "c", "theirs\n"));

		ResolveMerger full = merger(MergeStrategy.RECURSIVE, false, base);
		assertFalse(full.merge(ours, theirs));
		assertEquals(List.of("a", "b"), full.getUnmergedPaths());

		ResolveMerger checked = merger(MergeStrategy.RECURSIVE, true, base);
		assertFalse(checked.merge(ours, theirs));
		assertEquals(List.of("a"), checked.getUnmergedPaths());

		full = merger(MergeStrategy.RECURSIVE, false, base);
		assertTrue(full.merge(ours, clean));
		assertNotNull(full.getResultTreeId());
		checked = merger(MergeStrategy.RECURSIVE, true, base);
		assertTrue(checked.merge(ours, clean));
		assertNull(checked.getResultTreeId());
	}

	@Test
	public void keepsUnpairedAdditionsAroundDirectoryFileConflicts()
			throws Exception {
		// The walk does not pair the two a.c entries with each other, because
		// the directory a sorts after a.c. Each looks like an addition on one
		// side, and the full merge fails when it adds both.
		Map<String, Entry> base = tree("a/x", "1\n");
		Map<String, Entry> ours = tree("a", "file\n", "a.c", "ours\n");
		Map<String, Entry> theirs = tree("a/x", "1\n", "a.c", "theirs\n");
		Map<String, Entry> theirsDirectory = tree("a/x", "1\n", "a.c/b",
				"theirs\n");

		for (MergeStrategy strategy : STRATEGIES) {
			for (Map<String, Entry> t : List.of(theirs, theirsDirectory)) {
				ObjectId b = write(base);
				ObjectId o = write(ours);
				ObjectId th = write(t);
				assertNotEquals("true",
						outcome(merger(strategy, false, b), o, th));
				assertNotEquals("true",
						outcome(merger(strategy, true, b), o, th));
			}
		}
	}

	@Test
	public void comparesRawModes() throws Exception {
		// Base has a legacy mode, ours only normalized it, and theirs changed
		// the content.
		ObjectId x = blob("1\n2\n3\n");
		ObjectId y = blob("1\n2\nchanged\n");
		ObjectId base = rawTree("100664", "f", x);
		ObjectId ours = rawTree("100644", "f", x);
		ObjectId theirs = rawTree("100644", "f", y);
		ObjectId theirsLegacy = rawTree("100664", "f", y);
		ObjectId theirsExecutable = rawTree("100755", "f", y);
		// Same content, but the modes of all sides differ: a conflict.
		ObjectId theirsModeOnly = rawTree("100755", "f", x);

		for (MergeStrategy strategy : STRATEGIES) {
			for (ObjectId t : new ObjectId[] { theirs, theirsLegacy,
					theirsExecutable, theirsModeOnly }) {
				assertEquals(
						Boolean.valueOf(
								merger(strategy, false, base).merge(ours, t)),
						Boolean.valueOf(
								merger(strategy, true, base).merge(ours, t)));
			}
		}
	}

	@Test
	public void recursiveMergeWithSeveralMergeBases() throws Exception {
		try (TestRepository<InMemoryRepository> tr = new TestRepository<>(
				repo)) {
			RevCommit root = tr.commit().add("f", "1\n2\n3\n4\n5\n6\n7\n")
					.create();
			RevCommit left = tr.commit().parent(root)
					.add("f", "left\n2\n3\n4\n5\n6\n7\n").create();
			RevCommit right = tr.commit().parent(root)
					.add("f", "1\n2\n3\n4\n5\n6\nright\n").create();
			// Criss-cross: both merges have left and right as merge bases.
			RevCommit ours = tr.commit().parent(left).parent(right)
					.add("f", "left\n2\nours\n4\n5\n6\nright\n").create();
			RevCommit theirs = tr.commit().parent(right).parent(left)
					.add("f", "left\n2\n3\n4\ntheirs\n6\nright\n").create();
			RevCommit conflicting = tr.commit().parent(right).parent(left)
					.add("f", "left\n2\ntheirs\n4\n5\n6\nright\n").create();

			for (RevCommit t : new RevCommit[] { theirs, conflicting }) {
				boolean full = merger(MergeStrategy.RECURSIVE, false, null)
						.merge(ours, t);
				boolean checked = merger(MergeStrategy.RECURSIVE, true, null)
						.merge(ours, t);
				assertEquals(Boolean.valueOf(full), Boolean.valueOf(checked));
				assertEquals(Boolean.valueOf(t.equals(theirs)),
						Boolean.valueOf(checked));
			}
		}
	}

	private static String outcome(ResolveMerger m, ObjectId ours,
			ObjectId theirs) {
		try {
			return String.valueOf(m.merge(ours, theirs));
		} catch (Exception e) {
			return e.getClass().getName();
		}
	}

	private ResolveMerger merger(MergeStrategy strategy, boolean checkOnly,
			ObjectId base) throws Exception {
		ResolveMerger m = (ResolveMerger) strategy.newMerger(repo, true);
		m.setAttributesNodeProvider(repo.createAttributesNodeProvider());
		m.setCheckOnly(checkOnly);
		if (base != null) {
			m.setBase(base);
		}
		return m;
	}

	private static final class Entry {
		final FileMode mode;

		final ObjectId id;

		Entry(FileMode mode, ObjectId id) {
			this.mode = mode;
			this.id = id;
		}
	}

	private ObjectId blob(String content) throws Exception {
		return ins.insert(Constants.OBJ_BLOB, content.getBytes(UTF_8));
	}

	private Map<String, Entry> tree(String... pathsAndContents)
			throws Exception {
		Map<String, Entry> t = new TreeMap<>();
		for (int i = 0; i < pathsAndContents.length; i += 2) {
			t.put(pathsAndContents[i], new Entry(FileMode.REGULAR_FILE,
					blob(pathsAndContents[i + 1])));
		}
		return t;
	}

	private ObjectId treeWith(ObjectId subtree, String file, String content)
			throws Exception {
		TreeFormatter f = new TreeFormatter();
		f.append(file, FileMode.REGULAR_FILE, blob(content));
		f.append("sub", FileMode.TREE, subtree);
		ObjectId id = ins.insert(f);
		ins.flush();
		return id;
	}

	private ObjectId rawTree(String mode, String name, ObjectId id)
			throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write((mode + " " + name + "\0").getBytes(UTF_8));
		byte[] raw = new byte[Constants.OBJECT_ID_LENGTH];
		id.copyRawTo(raw, 0);
		out.write(raw);
		ObjectId tree = ins.insert(Constants.OBJ_TREE, out.toByteArray());
		ins.flush();
		return tree;
	}

	private ObjectId write(Map<String, Entry> t) throws Exception {
		DirCache dc = DirCache.newInCore();
		DirCacheBuilder b = dc.builder();
		for (Map.Entry<String, Entry> e : t.entrySet()) {
			DirCacheEntry dce = new DirCacheEntry(e.getKey());
			dce.setFileMode(e.getValue().mode);
			dce.setObjectId(e.getValue().id);
			b.add(dce);
		}
		b.finish();
		ObjectId id = dc.writeTree(ins);
		ins.flush();
		return id;
	}

	private Map<String, Entry> randomTree(Random random) throws Exception {
		Map<String, Entry> t = new TreeMap<>();
		if (random.nextInt(3) == 0) {
			t.put(".gitattributes",
					new Entry(FileMode.REGULAR_FILE, blob("*.bin binary\n")));
		}
		if (random.nextInt(4) == 0) {
			t.put("a/.gitattributes",
					new Entry(FileMode.REGULAR_FILE, blob("*.c -merge\n")));
		}
		int files = 1 + random.nextInt(8);
		for (int i = 0; i < files; i++) {
			put(t, randomPath(random), randomEntry(random));
		}
		return t;
	}

	private Map<String, Entry> mutate(Random random, Map<String, Entry> base)
			throws Exception {
		Map<String, Entry> t = new TreeMap<>(base);
		int edits = random.nextInt(4);
		for (int i = 0; i < edits; i++) {
			List<String> paths = new ArrayList<>(t.keySet());
			String path = paths.isEmpty() ? randomPath(random)
					: paths.get(random.nextInt(paths.size()));
			int op = random.nextInt(7);
			if (op < 3) {
				// Edit one line, so that edits on both sides conflict only if
				// they are close.
				List<String> lines = lines(random);
				lines.set(random.nextInt(lines.size()),
						"edit" + random.nextInt(3));
				put(t, path, new Entry(FileMode.REGULAR_FILE,
						blob(String.join("\n", lines))));
			} else if (op == 3) {
				t.remove(path);
			} else if (op == 4) {
				Entry e = t.get(path);
				if (e != null && FileMode.REGULAR_FILE.equals(e.mode)) {
					t.put(path, new Entry(FileMode.EXECUTABLE_FILE, e.id));
				}
			} else if (op == 5) {
				put(t, randomPath(random), randomEntry(random));
			} else {
				// Replace a file by a directory of the same name, or the
				// reverse.
				t.remove(path);
				put(t, path + "/" + NAMES[random.nextInt(NAMES.length)],
						new Entry(FileMode.REGULAR_FILE, blob("new\n")));
			}
		}
		return t;
	}

	private static void put(Map<String, Entry> t, String path, Entry e) {
		// Keep the tree valid: no file may be the parent of another path.
		t.keySet().removeIf(
				p -> p.startsWith(path + "/") || path.startsWith(p + "/"));
		t.put(path, e);
	}

	private static String randomPath(Random random) {
		StringBuilder p = new StringBuilder();
		int depth = 1 + random.nextInt(3);
		for (int i = 0; i < depth; i++) {
			if (i > 0) {
				p.append('/');
			}
			p.append(NAMES[random.nextInt(NAMES.length)]);
		}
		return p.toString();
	}

	private Entry randomEntry(Random random) throws Exception {
		int kind = random.nextInt(10);
		if (kind == 0) {
			return new Entry(FileMode.SYMLINK,
					blob("target" + random.nextInt(2)));
		}
		if (kind == 1) {
			byte[] raw = Constants.newMessageDigest()
					.digest(new byte[] { (byte) random.nextInt(2) });
			return new Entry(FileMode.GITLINK, ObjectId.fromRaw(raw));
		}
		FileMode mode = kind == 2 ? FileMode.EXECUTABLE_FILE
				: FileMode.REGULAR_FILE;
		return new Entry(mode, blob(String.join("\n", lines(random))));
	}

	private static List<String> lines(Random random) {
		List<String> lines = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			lines.add("line" + i);
		}
		if (random.nextInt(3) == 0) {
			lines.set(random.nextInt(lines.size()), "variant");
		}
		return lines;
	}
}
