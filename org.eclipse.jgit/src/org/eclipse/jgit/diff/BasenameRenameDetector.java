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

import static org.eclipse.jgit.diff.DiffEntry.Side.NEW;
import static org.eclipse.jgit.diff.DiffEntry.Side.OLD;
import static org.eclipse.jgit.storage.pack.PackConfig.DEFAULT_BIG_FILE_THRESHOLD;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jgit.api.errors.CanceledException;
import org.eclipse.jgit.attributes.Attribute;
import org.eclipse.jgit.diff.DiffEntry.ChangeType;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.AbbreviatedObjectId;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.ProgressMonitor;

/**
 * Detects renames and copies the way C Git's {@code diffcore-rename.c} does.
 * <p>
 * Destinations are paired in three passes, each one only looking at the
 * destinations left over by the previous ones:
 * <ol>
 * <li>sources with identical content, preferring unused sources with the same
 * basename;</li>
 * <li>when only renames are wanted, a source and a destination sharing a
 * basename which is unique on both sides, if they are similar enough;</li>
 * <li>every remaining destination is compared against every remaining source,
 * keeping only the best {@value #NUM_CANDIDATES_PER_DST} candidates per
 * destination, and candidates are then paired from the most to the least
 * similar.</li>
 * </ol>
 * <p>
 * Sources are deleted files, and when copies are detected also modified
 * files. A source paired with several destinations is reported as copied to
 * all but the last destination in path order, which is reported as renamed.
 * A modified file still exists and is therefore always reported as copied.
 * <p>
 * Content is binary if its {@code diff} attribute is unset (as with
 * {@code binary}), text if it is set, otherwise if it contains a NUL byte.
 * <p>
 * Unlike C Git, the memory used by source indexes is bounded. When they don't
 * all fit, sources are scored in blocks, which costs hashing destinations
 * once per block but doesn't change the result.
 */
class BasenameRenameDetector {
	/** Score of a perfect match, same scale as C Git to round alike. */
	static final int MAX_SCORE = 60000;

	/** Number of candidate sources remembered for each destination. */
	private static final int NUM_CANDIDATES_PER_DST = 4;

	/** Number of identical sources examined for a destination. */
	private static final int MAX_IDENTICAL_CANDIDATES = 100;

	/** Memory allowed to keep source indexes between destinations. */
	private static final long INDEX_CACHE_BUDGET = 64L * 1024 * 1024;

	private static final Comparator<DiffEntry> SRC_ORDER = Comparator
			.comparing(e -> e.oldPath);

	private static final Comparator<DiffEntry> DST_ORDER = Comparator
			.comparing(e -> e.newPath);

	private final ContentSource.Pair reader;

	/** All sources, sorted by path. */
	private final List<DiffEntry> srcs;

	/** All destinations, sorted by path. */
	private final List<DiffEntry> dsts;

	/**
	 * Number of times each source is used. A modified source starts at 1 as
	 * the file itself survives, so it can only ever be copied.
	 */
	private final int[] srcUsed;

	/** Index of the source paired with each destination, or -1. */
	private final int[] dstSrc;

	/** Score of the pair of each destination. */
	private final int[] dstScore;

	private final long[] srcSizes;

	private final long[] dstSizes;

	private final SpanSimilarityIndex[] srcIndexes;

	/** Sources not considered for content similarity. */
	private final BitSet srcSkipped;

	private long cachedBytes;

	private long cacheBudget = INDEX_CACHE_BUDGET;

	/** Index hashed for the next block, and its source. */
	private SpanSimilarityIndex pendingIndex;

	private int pendingSrc = -1;

	/** Set while scoring the matrix, when blocks control the cache. */
	private boolean inMatrix;

	private int currentDst = -1;

	private SpanSimilarityIndex currentDstIndex;

	private int renameScore = 50;

	private int renameLimit;

	private int bigFileThreshold = DEFAULT_BIG_FILE_THRESHOLD;

	private boolean skipBinaryFiles;

	private boolean detectCopies;

	private boolean useBasenames = true;

	private boolean overRenameLimit;

	private int neededRenameLimit;

	private List<DiffEntry> out;

	private List<DiffEntry> leftOverSrcs;

	private List<DiffEntry> leftOverDsts;

	BasenameRenameDetector(ContentSource.Pair reader, List<DiffEntry> deleted,
			List<DiffEntry> modified, List<DiffEntry> added) {
		this.reader = reader;

		srcs = new ArrayList<>(deleted.size() + modified.size());
		srcs.addAll(deleted);
		srcs.addAll(modified);
		srcs.sort(SRC_ORDER);

		dsts = new ArrayList<>(added);
		dsts.sort(DST_ORDER);

		srcUsed = new int[srcs.size()];
		for (int s = 0; s < srcs.size(); s++) {
			if (srcs.get(s).changeType != ChangeType.DELETE)
				srcUsed[s] = 1;
		}

		dstSrc = new int[dsts.size()];
		Arrays.fill(dstSrc, -1);
		dstScore = new int[dsts.size()];

		srcSizes = new long[srcs.size()];
		Arrays.fill(srcSizes, -1);
		dstSizes = new long[dsts.size()];
		Arrays.fill(dstSizes, -1);
		srcIndexes = new SpanSimilarityIndex[srcs.size()];
		srcSkipped = new BitSet(srcs.size());
	}

	void setRenameScore(int score) {
		renameScore = score;
	}

	void setRenameLimit(int limit) {
		renameLimit = limit;
	}

	void setBigFileThreshold(int threshold) {
		bigFileThreshold = threshold;
	}

	void setSkipBinaryFiles(boolean value) {
		skipBinaryFiles = value;
	}

	void setDetectCopies(boolean value) {
		detectCopies = value;
	}

	void setUseBasenames(boolean value) {
		useBasenames = value;
	}

	void setIndexCacheBudget(long budget) {
		cacheBudget = budget;
	}

	void compute(ProgressMonitor pm) throws IOException, CanceledException {
		if (pm == null)
			pm = NullProgressMonitor.INSTANCE;

		findExactRenames(pm);

		// A score of 100 only accepts identical content, and a negative
		// limit disables inexact rename detection.
		if (renameScore < 100 && renameLimit >= 0) {
			int minScore = renameScore * MAX_SCORE / 100;

			// Basenames are only used as a hint when looking for renames.
			// Callers wanting copies or broken pairs are willing to spend
			// more cycles, and do not want names to imply similarity.
			if (useBasenames && !detectCopies)
				findBasenameRenames(minScore + (MAX_SCORE - minScore) / 2, pm);

			findContentRenames(minScore, pm);
		}

		buildResult();
	}

	List<DiffEntry> getMatches() {
		return out;
	}

	List<DiffEntry> getLeftOverSources() {
		return leftOverSrcs;
	}

	List<DiffEntry> getLeftOverDestinations() {
		return leftOverDsts;
	}

	boolean isOverRenameLimit() {
		return overRenameLimit;
	}

	int getNeededRenameLimit() {
		return neededRenameLimit;
	}

	private void findExactRenames(ProgressMonitor pm)
			throws CanceledException {
		pm.beginTask(JGitText.get().renamesFindingExact, dsts.size());

		// Chain the sources having the same content in path order, so that
		// a used source can be unlinked in constant time.
		Map<AbbreviatedObjectId, int[]> groups = new HashMap<>();
		int[] next = new int[srcs.size()];
		int[] prev = new int[srcs.size()];
		for (int s = 0; s < srcs.size(); s++) {
			AbbreviatedObjectId id = srcs.get(s).oldId;
			int[] group = groups.get(id);
			next[s] = -1;
			if (group == null) {
				prev[s] = -1;
				groups.put(id, new int[] { s, s });
			} else {
				prev[s] = group[1];
				next[group[1]] = s;
				group[1] = s;
			}
		}

		for (int d = 0; d < dsts.size(); d++) {
			advanceOrCancel(pm);
			DiffEntry dst = dsts.get(d);
			int[] group = groups.get(dst.newId);
			if (group == null)
				continue;

			int best = -1;
			int bestScore = -1;
			int remaining = MAX_IDENTICAL_CANDIDATES;
			for (int s = group[0]; s >= 0; s = next[s]) {
				DiffEntry src = srcs.get(s);
				if (!RenameDetector.sameType(src.oldMode, dst.newMode))
					continue;
				if (srcUsed[s] > 0 && !detectCopies)
					continue;

				// Prefer sources not used yet, then the same basename.
				int score = srcUsed[s] == 0 ? 1 : 0;
				if (sameBasename(src.oldPath, dst.newPath))
					score++;
				if (score > bestScore) {
					best = s;
					bestScore = score;
					if (score == 2)
						break;
				}

				// Too many identical alternatives? Pick one.
				if (--remaining == 0)
					break;
			}

			if (best >= 0) {
				record(d, best, MAX_SCORE);
				if (!detectCopies) {
					// A used source can't be renamed again. Unlike C Git
					// drop it, so that many identical files don't make
					// this quadratic.
					unlink(group, next, prev, best);
				}
			}
		}
		pm.endTask();
	}

	private static void unlink(int[] group, int[] next, int[] prev, int s) {
		if (prev[s] >= 0)
			next[prev[s]] = next[s];
		else
			group[0] = next[s];
		if (next[s] >= 0)
			prev[next[s]] = prev[s];
		else
			group[1] = prev[s];
	}

	private void findBasenameRenames(int minScore, ProgressMonitor pm)
			throws IOException, CanceledException {
		Map<String, Integer> srcByName = new HashMap<>();
		int cnt = 0;
		for (int s = 0; s < srcs.size(); s++) {
			if (srcUsed[s] == 0) {
				putUnique(srcByName, basename(srcs.get(s).oldPath), s);
				cnt++;
			}
		}
		Map<String, Integer> dstByName = new HashMap<>();
		for (int d = 0; d < dsts.size(); d++) {
			if (dstSrc[d] < 0)
				putUnique(dstByName, basename(dsts.get(d).newPath), d);
		}

		pm.beginTask(JGitText.get().renamesFindingByBasename, cnt);
		for (int s = 0; s < srcs.size(); s++) {
			if (srcUsed[s] != 0)
				continue;
			advanceOrCancel(pm);

			String name = basename(srcs.get(s).oldPath);
			Integer d = dstByName.get(name);
			if (d == null || d.intValue() < 0
					|| srcByName.get(name).intValue() < 0)
				continue;

			int score = estimateSimilarity(s, d.intValue(), minScore);
			if (score < minScore)
				continue;
			record(d.intValue(), s, score);
		}
		pm.endTask();
	}

	private void findContentRenames(int minScore, ProgressMonitor pm)
			throws IOException, CanceledException {
		int[] activeSrcs = new int[srcs.size()];
		int srcCnt = 0;
		for (int s = 0; s < srcs.size(); s++) {
			if (detectCopies || srcUsed[s] == 0)
				activeSrcs[srcCnt++] = s;
		}
		int[] rows = new int[dsts.size()];
		int dstCnt = 0;
		for (int d = 0; d < dsts.size(); d++) {
			if (dstSrc[d] < 0)
				rows[dstCnt++] = d;
		}
		if (srcCnt == 0 || dstCnt == 0)
			return;

		// Limit the work to a square matrix of renameLimit on each side.
		if (0 < renameLimit && (long) srcCnt * dstCnt > (long) renameLimit
				* renameLimit) {
			overRenameLimit = true;
			neededRenameLimit = Math.max(srcCnt, dstCnt);
			return;
		}

		// Indexes of sources paired by exact or basename matching are not
		// needed anymore, give their room to the remaining sources.
		for (int s = 0; s < srcs.size(); s++) {
			if (!detectCopies && srcUsed[s] > 0)
				releaseSrc(s);
		}
		long[] matrixDstSizes = matrixDstSizes(rows, dstCnt);

		int slots = dstCnt * NUM_CANDIDATES_PER_DST;
		int[] candSrc = new int[slots];
		int[] candScore = new int[slots];
		int[] candName = new int[slots];
		Arrays.fill(candSrc, -1);

		pm.beginTask(JGitText.get().renamesFindingByContent,
				(int) Math.min(Integer.MAX_VALUE, (long) srcCnt * dstCnt));
		inMatrix = true;
		try {
			// Sources are split into blocks whose indexes fit in the cache,
			// so that each source is hashed once and each destination once
			// per block. Every destination still sees the sources in the
			// same order, so the candidates kept don't depend on the blocks.
			for (int start = 0; start < srcCnt;) {
				int end = fillBlock(activeSrcs, start, srcCnt, matrixDstSizes,
						minScore);
				for (int r = 0; r < dstCnt; r++) {
					int d = rows[r];
					int base = r * NUM_CANDIDATES_PER_DST;
					String dstPath = dsts.get(d).newPath;
					for (int i = start; i < end; i++) {
						if (pm.isCancelled()) {
							throw new CanceledException(
									JGitText.get().renameCancelled);
						}
						int s = activeSrcs[i];
						int score = estimateSimilarity(s, d, minScore);
						int name = sameBasename(srcs.get(s).oldPath, dstPath)
								? 1
								: 0;
						recordIfBetter(candSrc, candScore, candName, base, s,
								score, name);
					}
					pm.update(end - start);
				}
				currentDst = -1;
				currentDstIndex = null;
				if (end < srcCnt) {
					for (int i = start; i < end; i++)
						releaseSrc(activeSrcs[i]);
				}
				start = end;
			}
		} finally {
			inMatrix = false;
		}

		// Sort by score, then by name, keeping the order of the candidates
		// on ties so that earlier destinations and sources win.
		long[] order = new long[slots];
		int n = 0;
		for (int i = 0; i < slots; i++) {
			if (candSrc[i] >= 0 && candScore[i] >= minScore) {
				order[n++] = (((long) (MAX_SCORE - candScore[i])) << 33)
						| (((long) (1 - candName[i])) << 32) | i;
			}
		}
		Arrays.sort(order, 0, n);

		pairCandidates(order, n, rows, candSrc, candScore, false);
		if (detectCopies)
			pairCandidates(order, n, rows, candSrc, candScore, true);
		pm.endTask();
	}

	private void pairCandidates(long[] order, int n, int[] rows, int[] candSrc,
			int[] candScore, boolean copies) {
		for (int k = 0; k < n; k++) {
			int i = (int) (order[k] & 0xffffffffL);
			int d = rows[i / NUM_CANDIDATES_PER_DST];
			int s = candSrc[i];
			if (dstSrc[d] >= 0)
				continue; // already paired, either exact or by content
			if (!copies && srcUsed[s] > 0)
				continue;
			record(d, s, candScore[i]);
		}
	}

	private static void recordIfBetter(int[] candSrc, int[] candScore,
			int[] candName, int base, int src, int score, int name) {
		int worst = base;
		for (int i = base + 1; i < base + NUM_CANDIDATES_PER_DST; i++) {
			if (compareCandidates(candSrc[i], candScore[i], candName[i],
					candSrc[worst], candScore[worst], candName[worst]) > 0)
				worst = i;
		}
		if (compareCandidates(candSrc[worst], candScore[worst],
				candName[worst], src, score, name) > 0) {
			candSrc[worst] = src;
			candScore[worst] = score;
			candName[worst] = name;
		}
	}

	/**
	 * Compare two candidates, unused slots sorting last.
	 *
	 * @param aSrc
	 *            source of the first candidate, negative if unused.
	 * @param aScore
	 *            similarity score of the first candidate.
	 * @param aName
	 *            1 if the first candidate has the same basename, else 0.
	 * @param bSrc
	 *            source of the second candidate, negative if unused.
	 * @param bScore
	 *            similarity score of the second candidate.
	 * @param bName
	 *            1 if the second candidate has the same basename, else 0.
	 * @return a positive value if {@code a} is worse than {@code b}, a
	 *         negative one if it is better, 0 if they are equivalent.
	 */
	private static int compareCandidates(int aSrc, int aScore, int aName,
			int bSrc, int bScore, int bName) {
		if (aSrc < 0)
			return bSrc >= 0 ? 1 : 0;
		if (bSrc < 0)
			return -1;
		if (aScore == bScore)
			return bName - aName;
		return bScore - aScore;
	}

	private int estimateSimilarity(int s, int d, int minScore)
			throws IOException {
		DiffEntry src = srcs.get(s);
		DiffEntry dst = dsts.get(d);

		// Only regular files are compared; other types are only paired
		// when they are identical.
		if (!isFile(src.oldMode) || !isFile(dst.newMode))
			return 0;

		long srcSize = srcSize(s);
		long dstSize = dstSize(d);
		long max = Math.max(srcSize, dstSize);
		long delta = max - Math.min(srcSize, dstSize);

		// Edits changing the size so drastically can't reach the score.
		if (max * (MAX_SCORE - minScore) < delta * MAX_SCORE)
			return 0;
		if (max > bigFileThreshold || dstSize == 0)
			return 0;

		SpanSimilarityIndex srcIndex = srcIndex(s);
		if (srcIndex == null)
			return 0;
		SpanSimilarityIndex dstIndex = dstIndex(d);
		if (dstIndex == null)
			return 0;

		// How much of the destination came from the source?
		return (int) (srcIndex.common(dstIndex) * MAX_SCORE / max);
	}

	private long srcSize(int s) throws IOException {
		long size = srcSizes[s];
		if (size < 0) {
			size = reader.size(OLD, srcs.get(s));
			srcSizes[s] = size;
		}
		return size;
	}

	private long dstSize(int d) throws IOException {
		long size = dstSizes[d];
		if (size < 0) {
			size = reader.size(NEW, dsts.get(d));
			dstSizes[d] = size;
		}
		return size;
	}

	private SpanSimilarityIndex srcIndex(int s) throws IOException {
		SpanSimilarityIndex index = srcIndexes[s];
		if (index != null || srcSkipped.get(s))
			return index;

		index = hash(OLD, srcs.get(s));
		if (index == null) {
			srcSkipped.set(s);
		} else if (!inMatrix
				&& cachedBytes + index.getSizeInBytes() <= cacheBudget) {
			// While scoring the matrix only fillBlock decides what is cached.
			cacheSrc(s, index);
		}
		return index;
	}

	private void cacheSrc(int s, SpanSimilarityIndex index) {
		srcIndexes[s] = index;
		cachedBytes += index.getSizeInBytes();
	}

	private void releaseSrc(int s) {
		SpanSimilarityIndex index = srcIndexes[s];
		if (index != null) {
			cachedBytes -= index.getSizeInBytes();
			srcIndexes[s] = null;
		}
	}

	/**
	 * Hash the sources of the next block, starting at {@code start}, until
	 * the next index doesn't fit in the cache.
	 * <p>
	 * At least one new index is cached per block, so that every block makes
	 * progress. The index which didn't fit is kept to start the next block.
	 *
	 * @param activeSrcs
	 *            sources taking part in the matrix.
	 * @param start
	 *            position in {@code activeSrcs} of the first source of the
	 *            block.
	 * @param srcCnt
	 *            number of sources in {@code activeSrcs}.
	 * @param matrixDstSizes
	 *            sorted sizes of the destinations which may be scored.
	 * @param minScore
	 *            minimum score of a rename.
	 * @return position after the last source of the block.
	 * @throws IOException
	 *             a source cannot be read.
	 */
	private int fillBlock(int[] activeSrcs, int start, int srcCnt,
			long[] matrixDstSizes, int minScore) throws IOException {
		boolean filled = false;
		for (int i = start; i < srcCnt; i++) {
			int s = activeSrcs[i];
			if (srcIndexes[s] != null || srcSkipped.get(s)
					|| !mayMatch(s, matrixDstSizes, minScore))
				continue;

			SpanSimilarityIndex index;
			if (s == pendingSrc) {
				index = pendingIndex;
				pendingSrc = -1;
				pendingIndex = null;
			} else {
				index = hash(OLD, srcs.get(s));
				if (index == null) {
					srcSkipped.set(s);
					continue;
				}
			}
			if (filled
					&& cachedBytes + index.getSizeInBytes() > cacheBudget) {
				pendingSrc = s;
				pendingIndex = index;
				return i;
			}
			cacheSrc(s, index);
			filled = true;
		}
		return srcCnt;
	}

	// Sizes, sorted, of the destinations whose content may be scored.
	private long[] matrixDstSizes(int[] rows, int dstCnt) throws IOException {
		long[] sizes = new long[dstCnt];
		int n = 0;
		for (int r = 0; r < dstCnt; r++) {
			int d = rows[r];
			if (!isFile(dsts.get(d).newMode))
				continue;
			long size = dstSize(d);
			if (0 < size && size <= bigFileThreshold)
				sizes[n++] = size;
		}
		long[] result = Arrays.copyOf(sizes, n);
		Arrays.sort(result);
		return result;
	}

	// Check if the content of a source would be scored against at least one
	// destination by estimateSimilarity, so that only the indexes really
	// needed are computed.
	private boolean mayMatch(int s, long[] matrixDstSizes, int minScore)
			throws IOException {
		if (!isFile(srcs.get(s).oldMode))
			return false;
		long size = srcSize(s);
		if (size > bigFileThreshold)
			return false;

		// The size check accepts a destination of size d if and only if
		// d * MAX_SCORE >= size * minScore and d * minScore <= size *
		// MAX_SCORE. The smallest d passing the former is the best bet for
		// the latter.
		long min = (size * minScore + MAX_SCORE - 1) / MAX_SCORE;
		int i = Arrays.binarySearch(matrixDstSizes, min);
		if (i < 0)
			i = -i - 1;
		return i < matrixDstSizes.length
				&& matrixDstSizes[i] * minScore <= size * MAX_SCORE;
	}

	private SpanSimilarityIndex dstIndex(int d) throws IOException {
		if (currentDst != d) {
			currentDstIndex = hash(NEW, dsts.get(d));
			currentDst = d;
		}
		return currentDstIndex;
	}

	private SpanSimilarityIndex hash(DiffEntry.Side side, DiffEntry ent)
			throws IOException {
		ObjectLoader loader = reader.open(side, ent);
		boolean binary = isBinary(ent, loader);
		if (binary && skipBinaryFiles)
			return null;
		return SpanSimilarityIndex.create(loader, !binary);
	}

	private static boolean isBinary(DiffEntry ent, ObjectLoader loader)
			throws IOException {
		// Like C Git, "-diff" (which "binary" expands to) and "diff" take
		// precedence over the content.
		Attribute diff = ent.getDiffAttribute();
		if (diff != null) {
			switch (diff.getState()) {
			case UNSET:
				return true;
			case SET:
				return false;
			default:
				break;
			}
		}
		return SpanSimilarityIndex.isBinary(loader);
	}

	private void record(int d, int s, int score) {
		dstSrc[d] = s;
		dstScore[d] = score;
		srcUsed[s]++;
	}

	private void buildResult() {
		int[] remaining = srcUsed.clone();
		out = new ArrayList<>();
		leftOverDsts = new ArrayList<>();
		for (int d = 0; d < dsts.size(); d++) {
			int s = dstSrc[d];
			if (s < 0) {
				leftOverDsts.add(dsts.get(d));
				continue;
			}
			ChangeType type = --remaining[s] > 0 ? ChangeType.COPY
					: ChangeType.RENAME;
			out.add(DiffEntry.pair(type, srcs.get(s), dsts.get(d),
					dstScore[d] * 100 / MAX_SCORE));
		}

		leftOverSrcs = new ArrayList<>();
		for (int s = 0; s < srcs.size(); s++) {
			DiffEntry src = srcs.get(s);
			if (src.changeType == ChangeType.DELETE && srcUsed[s] == 0)
				leftOverSrcs.add(src);
		}
	}

	private void advanceOrCancel(ProgressMonitor pm) throws CanceledException {
		if (pm.isCancelled()) {
			throw new CanceledException(JGitText.get().renameCancelled);
		}
		pm.update(1);
	}

	private static void putUnique(Map<String, Integer> map, String name,
			int idx) {
		if (map.containsKey(name))
			map.put(name, Integer.valueOf(-1));
		else
			map.put(name, Integer.valueOf(idx));
	}

	static String basename(String path) {
		return path.substring(path.lastIndexOf('/') + 1);
	}

	static boolean sameBasename(String a, String b) {
		int aStart = a.lastIndexOf('/') + 1;
		int bStart = b.lastIndexOf('/') + 1;
		int len = a.length() - aStart;
		return len == b.length() - bStart
				&& a.regionMatches(aStart, b, bStart, len);
	}

	private static boolean isFile(FileMode mode) {
		return (mode.getBits() & FileMode.TYPE_MASK) == FileMode.TYPE_FILE;
	}
}
