/*
 * Copyright (C) 2026, vogella GmbH and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.commitgraph;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jgit.internal.storage.commitgraph.CommitGraph.CommitData;
import org.eclipse.jgit.junit.JGitTestUtil;
import org.eclipse.jgit.junit.LocalDiskRepositoryTestCase;
import org.eclipse.jgit.lib.ConfigConstants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.util.FileUtils;
import org.eclipse.jgit.util.SystemReader;
import org.junit.Before;
import org.junit.Test;

/**
 * Test reading a split commit-graph written by C Git with
 * {@code git commit-graph write --split=no-merge --changed-paths} in three
 * layers. The top layer contains an octopus merge of commits in lower layers.
 */
public class CommitGraphChainTest extends LocalDiskRepositoryTestCase {

	public static final String RESOURCES = "commit-graphs/";

	public static final String CHAIN = "commit-graph-chain";

	public static final String BASE = "ef2420e2673fd6c04171b5aac5c41cbb6610759b";

	public static final String MIDDLE = "82091bd099218322ff6c0f4df50f46d49e4e5072";

	public static final String TOP = "e7cd9d478fe98e42222adb891e18a018aa0a3f38";

	private static final ObjectId FIRST_COMMIT = ObjectId
			.fromString("2df14935bd5c19b7010514efd3339376a1e1e092");

	private static final ObjectId LAST_COMMIT = ObjectId
			.fromString("b4ac42716bc7dbac522603bd3570939c2809ff5d");

	private File dir;

	private File chain;

	@Override
	@Before
	public void setUp() throws Exception {
		super.setUp();
		dir = createTempDirectory("commit-graphs");
		chain = copyChain(dir);
	}

	@Test
	public void readsAllLayers() throws Exception {
		CommitGraph graph = CommitGraphLoader.openChain(chain);

		Map<ObjectId, Expected> expected = readExpected();
		assertEquals(expected.size(), graph.getCommitCnt());
		for (Expected e : expected.values()) {
			int pos = graph.findGraphPosition(e.id);
			assertTrue(pos >= 0);
			assertEquals(e.id, graph.getObjectId(pos));
			CommitData data = graph.getCommitData(pos);
			List<ObjectId> parents = new ArrayList<>();
			for (int p : data.getParents()) {
				parents.add(graph.getObjectId(p));
			}
			assertEquals(e.parents, parents);
		}
		assertEquals(-1, graph.findGraphPosition(ObjectId.zeroId()));
		assertNull(graph.getCommitData(expected.size()));
		assertNull(graph.getObjectId(-1));
	}

	@Test
	public void readsChangedPathFiltersOfAllLayers() throws Exception {
		SystemReader.getInstance().getJGitConfig().setInt(
				ConfigConstants.CONFIG_COMMIT_GRAPH_SECTION, null,
				ConfigConstants.CONFIG_KEY_CHANGED_PATHS_VERSION, 2);
		CommitGraph graph = CommitGraphLoader.openChain(chain);

		for (Expected e : readExpected().values()) {
			if (e.changedFile == null) {
				continue;
			}
			ChangedPathFilter filter = graph
					.getChangedPathFilter(graph.findGraphPosition(e.id));
			assertNotNull(filter);
			assertTrue(filter.maybeContains(e.changedFile.getBytes(UTF_8)));
		}
	}

	@Test
	public void ignoresLayersAboveMissingLayer() throws Exception {
		FileUtils.delete(layerFile(dir, MIDDLE));

		CommitGraph graph = CommitGraphLoader.openChain(chain);

		assertEquals(3, graph.getCommitCnt());
		assertTrue(graph.findGraphPosition(FIRST_COMMIT) >= 0);
		assertEquals(-1, graph.findGraphPosition(LAST_COMMIT));
	}

	@Test
	public void ignoresLayerWithOtherBase() throws Exception {
		writeChain(chain, BASE, TOP);

		CommitGraph graph = CommitGraphLoader.openChain(chain);

		assertEquals(3, graph.getCommitCnt());
		assertEquals(-1, graph.findGraphPosition(LAST_COMMIT));
	}

	@Test
	public void rejectsChainWithoutBaseLayer() throws Exception {
		writeChain(chain, MIDDLE, TOP);

		assertThrows(CommitGraphFormatException.class,
				() -> CommitGraphLoader.openChain(chain));
	}

	@Test
	public void rejectsInvalidChainFile() throws Exception {
		writeChain(chain, "not a hash");

		assertThrows(CommitGraphFormatException.class,
				() -> CommitGraphLoader.openChain(chain));
	}

	@Test
	public void opensBaseLayerAlone() throws Exception {
		assertEquals(3,
				CommitGraphLoader.open(layerFile(dir, BASE)).getCommitCnt());
	}

	@Test
	public void rejectsLayerWithBaseGraphsAlone() {
		assertThrows(CommitGraphFormatException.class,
				() -> CommitGraphLoader.open(layerFile(dir, TOP)));
	}

	/**
	 * Copy the chain and its layers into a directory.
	 *
	 * @param target
	 *            directory to copy to
	 * @return the chain file
	 * @throws Exception
	 *             if copying fails
	 */
	public static File copyChain(File target) throws Exception {
		FileUtils.mkdirs(target, true);
		for (String id : new String[] { BASE, MIDDLE, TOP }) {
			JGitTestUtil.copyTestResource(RESOURCES + layerName(id),
					layerFile(target, id));
		}
		File chainFile = new File(target, CHAIN);
		JGitTestUtil.copyTestResource(RESOURCES + CHAIN, chainFile);
		return chainFile;
	}

	public static void writeChain(File chainFile, String... ids)
			throws Exception {
		Files.writeString(chainFile.toPath(), String.join("\n", ids) + '\n',
				UTF_8);
	}

	private static File layerFile(File target, String id) {
		return new File(target, layerName(id));
	}

	private static String layerName(String id) {
		return "graph-" + id + ".graph";
	}

	// expected.txt was written by C Git: commit, changed file or "-", parents
	private Map<ObjectId, Expected> readExpected() throws Exception {
		File f = new File(dir, "expected.txt");
		JGitTestUtil.copyTestResource(RESOURCES + "expected.txt", f);
		Map<ObjectId, Expected> result = new LinkedHashMap<>();
		for (String line : Files.readAllLines(f.toPath(), UTF_8)) {
			String[] fields = line.split(" ");
			List<ObjectId> parents = new ArrayList<>();
			for (int i = 2; i < fields.length; i++) {
				parents.add(ObjectId.fromString(fields[i]));
			}
			ObjectId id = ObjectId.fromString(fields[0]);
			result.put(id, new Expected(id,
					"-".equals(fields[1]) ? null : fields[1], parents));
		}
		return result;
	}

	private record Expected(ObjectId id, String changedFile,
			List<ObjectId> parents) {
	}
}
