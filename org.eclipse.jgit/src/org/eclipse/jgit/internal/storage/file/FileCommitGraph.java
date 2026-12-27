/*
 * Copyright (C) 2022, Tencent.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.file;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.text.MessageFormat;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.internal.storage.commitgraph.CommitGraphFormatException;
import org.eclipse.jgit.internal.storage.commitgraph.CommitGraphLoader;
import org.eclipse.jgit.internal.storage.commitgraph.CommitGraph;
import org.eclipse.jgit.lib.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Traditional file system for commit-graph.
 * <p>
 * This is the commit-graph file representation for a Git object database. Like
 * C Git it reads {@code objects/info/commit-graph}, or the split commit-graph
 * listed in {@code objects/info/commit-graphs/commit-graph-chain} if that file
 * does not exist. Each call to {@link FileCommitGraph#get()} will recheck for
 * newer versions.
 */
public class FileCommitGraph {
	private final static Logger LOG = LoggerFactory
			.getLogger(FileCommitGraph.class);

	private static final String COMMIT_GRAPH_CHAIN = "info/commit-graphs/commit-graph-chain"; //$NON-NLS-1$

	private final AtomicReference<GraphSnapshot> baseGraph;

	/**
	 * Initialize a reference to an on-disk commit-graph.
	 *
	 * @param objectsDir
	 *            the location of the <code>objects</code> directory.
	 */
	FileCommitGraph(File objectsDir) {
		this.baseGraph = new AtomicReference<>(new GraphSnapshot(
				new File(objectsDir, Constants.INFO_COMMIT_GRAPH),
				new File(objectsDir, COMMIT_GRAPH_CHAIN)));
	}

	/**
	 * The method will first scan whether the ".git/objects/info/commit-graph"
	 * file or the commit-graph chain file has been modified, if so, it will
	 * re-parse them, otherwise it will return the same result as the last time.
	 *
	 * @return commit-graph or null if commit-graph file does not exist or
	 *         corrupt.
	 */
	CommitGraph get() {
		GraphSnapshot original = baseGraph.get();
		synchronized (baseGraph) {
			GraphSnapshot o, n;
			do {
				o = baseGraph.get();
				if (o != original) {
					// Another thread did the scan for us, while we
					// were blocked on the monitor above.
					//
					return o.getCommitGraph();
				}
				n = o.refresh();
				if (n == o) {
					return n.getCommitGraph();
				}
			} while (!baseGraph.compareAndSet(o, n));
			return n.getCommitGraph();
		}
	}

	private static final class GraphSnapshot {
		private final File file;

		private final File chainFile;

		private final FileSnapshot snapshot;

		private final FileSnapshot chainSnapshot;

		private final CommitGraph graph;

		GraphSnapshot(@NonNull File file, @NonNull File chainFile) {
			this(file, chainFile, null, null, null);
		}

		GraphSnapshot(@NonNull File file, @NonNull File chainFile,
				FileSnapshot snapshot, FileSnapshot chainSnapshot,
				CommitGraph graph) {
			this.file = file;
			this.chainFile = chainFile;
			this.snapshot = snapshot;
			this.chainSnapshot = chainSnapshot;
			this.graph = graph;
		}

		CommitGraph getCommitGraph() {
			return graph;
		}

		GraphSnapshot refresh() {
			if (graph == null && snapshot == null && !file.exists()
					&& !chainFile.exists()) {
				// no commit-graph file
				return this;
			}
			if (snapshot != null && !snapshot.isModified(file)
					&& !chainSnapshot.isModified(chainFile)) {
				// commit-graph files were not modified
				return this;
			}
			FileSnapshot s = save(file);
			FileSnapshot cs = save(chainFile);
			CommitGraph g = open(file, false);
			if (g == null) {
				g = open(chainFile, true);
			}
			return new GraphSnapshot(file, chainFile, s, cs, g);
		}

		private static FileSnapshot save(File f) {
			return f.exists() ? FileSnapshot.save(f)
					: FileSnapshot.MISSING_FILE;
		}

		private static CommitGraph open(File f, boolean chain) {
			try {
				return chain ? CommitGraphLoader.openChain(f)
						: CommitGraphLoader.open(f);
			} catch (FileNotFoundException noFile) {
				// ignore if file do not exist
				return null;
			} catch (IOException e) {
				if (e instanceof CommitGraphFormatException) {
					LOG.warn(MessageFormat
							.format(JGitText.get().corruptCommitGraph, f), e);
				} else {
					LOG.error(MessageFormat.format(
							JGitText.get().exceptionWhileLoadingCommitGraph, f),
							e);
				}
				return null;
			}
		}
	}
}
