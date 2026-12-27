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

import java.util.List;

import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.ObjectId;

/**
 * A split commit-graph: the layers of a {@code commit-graph-chain} read as one
 * commit-graph.
 * <p>
 * Graph positions count through the layers, base-most first. C Git writes the
 * parent positions in every layer in the same way, so they need no translation.
 */
class CommitGraphChain implements CommitGraph {

	/** Layers in chain file order: the base first, the newest last. */
	private final CommitGraph[] layers;

	/** Number of commits in the layers below each layer. */
	private final int[] offsets;

	private final int commitCnt;

	CommitGraphChain(List<? extends CommitGraph> layers)
			throws CommitGraphFormatException {
		this.layers = layers.toArray(new CommitGraph[0]);
		this.offsets = new int[this.layers.length];
		long count = 0;
		for (int i = 0; i < this.layers.length; i++) {
			offsets[i] = (int) count;
			count += this.layers[i].getCommitCnt();
			if (count > Integer.MAX_VALUE) {
				throw new CommitGraphFormatException(
						JGitText.get().commitGraphFileIsTooLargeForJgit);
			}
		}
		this.commitCnt = (int) count;
	}

	@Override
	public int findGraphPosition(AnyObjectId commit) {
		// newer commits are more likely to be looked up, they are on top
		for (int i = layers.length - 1; i >= 0; i--) {
			int pos = layers[i].findGraphPosition(commit);
			if (pos >= 0) {
				return offsets[i] + pos;
			}
		}
		return -1;
	}

	@Override
	public CommitData getCommitData(int graphPos) {
		if (graphPos < 0 || graphPos >= commitCnt) {
			return null;
		}
		int i = layerOf(graphPos);
		return layers[i].getCommitData(graphPos - offsets[i]);
	}

	@Override
	public ObjectId getObjectId(int graphPos) {
		if (graphPos < 0 || graphPos >= commitCnt) {
			return null;
		}
		int i = layerOf(graphPos);
		return layers[i].getObjectId(graphPos - offsets[i]);
	}

	@Override
	public ChangedPathFilter getChangedPathFilter(int graphPos) {
		if (graphPos < 0 || graphPos >= commitCnt) {
			return null;
		}
		int i = layerOf(graphPos);
		return layers[i].getChangedPathFilter(graphPos - offsets[i]);
	}

	@Override
	public long getCommitCnt() {
		return commitCnt;
	}

	private int layerOf(int graphPos) {
		int low = 0;
		int high = offsets.length - 1;
		while (low < high) {
			int mid = (low + high + 1) >>> 1;
			if (offsets[mid] <= graphPos) {
				low = mid;
			} else {
				high = mid - 1;
			}
		}
		return low;
	}
}
