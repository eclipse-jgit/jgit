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

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;

import org.eclipse.jgit.internal.storage.commitgraph.CommitGraph;
import org.eclipse.jgit.internal.storage.commitgraph.CommitGraphChainTest;
import org.eclipse.jgit.junit.JGitTestUtil;
import org.eclipse.jgit.junit.LocalDiskRepositoryTestCase;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.Before;
import org.junit.Test;

public class FileCommitGraphTest extends LocalDiskRepositoryTestCase {

	private static final ObjectId CHAIN_COMMIT = ObjectId
			.fromString("b4ac42716bc7dbac522603bd3570939c2809ff5d");

	private File objects;

	private File graphs;

	@Override
	@Before
	public void setUp() throws Exception {
		super.setUp();
		objects = createTempDirectory("objects");
		graphs = new File(objects, "info/commit-graphs");
	}

	@Test
	public void noCommitGraph() {
		assertNull(new FileCommitGraph(objects).get());
	}

	@Test
	public void readsChain() throws Exception {
		CommitGraphChainTest.copyChain(graphs);

		CommitGraph graph = new FileCommitGraph(objects).get();

		assertEquals(10, graph.getCommitCnt());
		assertTrue(graph.findGraphPosition(CHAIN_COMMIT) >= 0);
	}

	@Test
	public void prefersCommitGraphFile() throws Exception {
		CommitGraphChainTest.copyChain(graphs);
		JGitTestUtil.copyTestResource("commit-graph.v1",
				new File(objects, Constants.INFO_COMMIT_GRAPH));

		CommitGraph graph = new FileCommitGraph(objects).get();

		assertEquals(-1, graph.findGraphPosition(CHAIN_COMMIT));
	}

	@Test
	public void readsChainIfCommitGraphFileIsCorrupt() throws Exception {
		CommitGraphChainTest.copyChain(graphs);
		Files.writeString(
				new File(objects, Constants.INFO_COMMIT_GRAPH).toPath(),
				"corrupt", UTF_8);

		CommitGraph graph = new FileCommitGraph(objects).get();

		assertTrue(graph.findGraphPosition(CHAIN_COMMIT) >= 0);
	}

	@Test
	public void reloadsChangedChain() throws Exception {
		File chain = CommitGraphChainTest.copyChain(graphs);
		FileCommitGraph fileGraph = new FileCommitGraph(objects);
		assertEquals(10, fileGraph.get().getCommitCnt());

		CommitGraphChainTest.writeChain(chain, CommitGraphChainTest.BASE);

		assertEquals(3, fileGraph.get().getCommitCnt());
	}

	@Test
	public void readsChainCreatedLater() throws Exception {
		FileCommitGraph fileGraph = new FileCommitGraph(objects);
		assertNull(fileGraph.get());

		CommitGraphChainTest.copyChain(graphs);

		assertEquals(10, fileGraph.get().getCommitCnt());
	}
}
