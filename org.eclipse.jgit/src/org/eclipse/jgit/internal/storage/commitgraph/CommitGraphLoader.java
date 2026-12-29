/*
 * Copyright (C) 2022, Tencent.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.commitgraph;

import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.CHUNK_ID_BASE_GRAPHS_LIST;
import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.CHUNK_ID_BLOOM_FILTER_DATA;
import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.CHUNK_ID_BLOOM_FILTER_INDEX;
import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.CHUNK_ID_COMMIT_DATA;
import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.CHUNK_ID_EXTRA_EDGE_LIST;
import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.CHUNK_ID_OID_FANOUT;
import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.CHUNK_ID_OID_LOOKUP;
import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.CHUNK_LOOKUP_WIDTH;
import static org.eclipse.jgit.internal.storage.commitgraph.CommitGraphConstants.COMMIT_GRAPH_MAGIC;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.Config;
import org.eclipse.jgit.lib.ConfigConstants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.util.IO;
import org.eclipse.jgit.util.NB;
import org.eclipse.jgit.util.RawParseUtils;
import org.eclipse.jgit.util.SystemReader;
import org.eclipse.jgit.util.io.SilentFileInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The loader returns the representation of the commit-graph file content.
 */
public class CommitGraphLoader {

	private final static Logger LOG = LoggerFactory
			.getLogger(CommitGraphLoader.class);

	/**
	 * Open an existing commit-graph file for reading.
	 * <p>
	 * The format of the file will be automatically detected and a proper access
	 * implementation for that format will be constructed and returned to the
	 * caller. The file may or may not be held open by the returned instance.
	 *
	 * @param graphFile
	 *            existing commit-graph to read.
	 * @return a copy of the commit-graph file in memory
	 * @throws FileNotFoundException
	 *             the file does not exist.
	 * @throws CommitGraphFormatException
	 *             commit-graph file's format is different from we expected.
	 * @throws java.io.IOException
	 *             the file exists but could not be read due to security errors
	 *             or unexpected data corruption.
	 */
	public static CommitGraph open(File graphFile) throws FileNotFoundException,
			CommitGraphFormatException, IOException {
		CommitGraphV1 graph = openFile(graphFile, readChangedPathsVersion());
		if (graph.getBaseGraphCount() != 0) {
			throw new CommitGraphFormatException(
					JGitText.get().commitGraphBaseGraphsInvalid);
		}
		return graph;
	}

	/**
	 * Open a split commit-graph from its {@code commit-graph-chain} file.
	 * <p>
	 * The layers are read from the {@code graph-<hash>.graph} files next to the
	 * chain file. If a layer above the base cannot be read or does not match
	 * the chain, it and the layers above it are left out, like C Git does.
	 *
	 * @param chainFile
	 *            the {@code commit-graph-chain} file
	 * @return the commits of all readable layers as one commit-graph
	 * @throws FileNotFoundException
	 *             the chain file or its base layer does not exist.
	 * @throws CommitGraphFormatException
	 *             the chain file or its base layer is invalid.
	 * @throws IOException
	 *             a file exists but could not be read.
	 * @since 8.1
	 */
	public static CommitGraph openChain(File chainFile)
			throws FileNotFoundException, CommitGraphFormatException,
			IOException {
		List<ObjectId> ids = readChain(chainFile);
		int changedPathsVersion = readChangedPathsVersion();
		List<CommitGraphV1> layers = new ArrayList<>(ids.size());
		for (int i = 0; i < ids.size(); i++) {
			File layerFile = new File(chainFile.getParentFile(),
					"graph-" + ids.get(i).name() + ".graph"); //$NON-NLS-1$ //$NON-NLS-2$
			try {
				CommitGraphV1 layer = openFile(layerFile, changedPathsVersion);
				checkBaseGraphs(layer, ids, i);
				layers.add(layer);
			} catch (IOException e) {
				if (i == 0) {
					throw e;
				}
				LOG.warn(MessageFormat.format(
						JGitText.get().commitGraphChainLayerIgnored, layerFile,
						chainFile), e);
				break;
			}
		}
		return layers.size() == 1 ? layers.get(0)
				: new CommitGraphChain(layers);
	}

	private static List<ObjectId> readChain(File chainFile) throws IOException {
		byte[] content = IO.readFully(chainFile);
		List<ObjectId> ids = new ArrayList<>();
		for (String line : RawParseUtils.decode(content).split("\\n")) { //$NON-NLS-1$
			String hash = line.trim();
			if (hash.isEmpty()) {
				continue;
			}
			try {
				ids.add(ObjectId.fromString(hash));
			} catch (IllegalArgumentException e) {
				throw new CommitGraphFormatException(MessageFormat.format(
						JGitText.get().commitGraphChainInvalid, chainFile), e);
			}
		}
		if (ids.isEmpty()) {
			throw new CommitGraphFormatException(MessageFormat
					.format(JGitText.get().commitGraphChainInvalid, chainFile));
		}
		return ids;
	}

	private static void checkBaseGraphs(CommitGraphV1 layer, List<ObjectId> ids,
			int position) throws CommitGraphFormatException {
		boolean valid = layer.getBaseGraphCount() == position;
		for (int i = 0; valid && i < position; i++) {
			valid = ids.get(i).equals(layer.getBaseGraphId(i));
		}
		if (!valid) {
			throw new CommitGraphFormatException(
					JGitText.get().commitGraphBaseGraphsInvalid);
		}
	}

	private static CommitGraphV1 openFile(File graphFile,
			int changedPathsVersion) throws FileNotFoundException,
			CommitGraphFormatException, IOException {
		try (SilentFileInputStream fd = new SilentFileInputStream(graphFile)) {
			try {
				return readFile(fd, changedPathsVersion);
			} catch (CommitGraphFormatException fe) {
				throw fe;
			} catch (IOException ioe) {
				throw new IOException(MessageFormat.format(
						JGitText.get().unreadableCommitGraph,
						graphFile.getAbsolutePath()), ioe);
			}
		}
	}

	/**
	 * Read an existing commit-graph file from a buffered stream.
	 * <p>
	 * The format of the file will be automatically detected and a proper access
	 * implementation for that format will be constructed and returned to the
	 * caller. The file may or may not be held open by the returned instance.
	 *
	 * @param fd
	 *            stream to read the commit-graph file from. The stream must be
	 *            buffered as some small IOs are performed against the stream.
	 *            The caller is responsible for closing the stream.
	 *
	 * @return a copy of the commit-graph file in memory
	 * @throws CommitGraphFormatException
	 *             the commit-graph file's format is different from we expected.
	 * @throws java.io.IOException
	 *             the stream cannot be read.
	 */
	public static CommitGraph read(InputStream fd)
			throws CommitGraphFormatException, IOException {
		return read(fd, readChangedPathsVersion());
	}

	private static int readChangedPathsVersion() throws IOException {
		int changedPathsVersion;
		try {
			Config config = SystemReader.getInstance().getJGitConfig();
			Integer version = config.getInt(
					ConfigConstants.CONFIG_COMMIT_GRAPH_SECTION,
					ConfigConstants.CONFIG_KEY_CHANGED_PATHS_VERSION);
			if (version != null) {
				changedPathsVersion = version.intValue();
			} else {
				changedPathsVersion = config.getBoolean(
						ConfigConstants.CONFIG_COMMIT_GRAPH_SECTION,
						ConfigConstants.CONFIG_KEY_READ_CHANGED_PATHS, false)
								? -1
								: 0;
			}
		} catch (ConfigInvalidException | IllegalArgumentException e) {
			// Use the default value if, for some reason, the config couldn't be
			// read.
			changedPathsVersion = 0;
		}
		return changedPathsVersion;
	}

	/**
	 * Read an existing commit-graph file from a buffered stream.
	 * <p>
	 * The format of the file will be automatically detected and a proper access
	 * implementation for that format will be constructed and returned to the
	 * caller. The file may or may not be held open by the returned instance.
	 *
	 * @param fd
	 *            stream to read the commit-graph file from. The stream must be
	 *            buffered as some small IOs are performed against the stream.
	 *            The caller is responsible for closing the stream.
	 *
	 * @param changedPathsVersion
	 *            the version of changed path bloom filters to read (-1 for any
	 *            supported version, 0 to disable reading, 1 for v1, etc.).
	 *
	 * @return a copy of the commit-graph file in memory
	 * @throws CommitGraphFormatException
	 *             the commit-graph file's format is different from we expected.
	 * @throws java.io.IOException
	 *             the stream cannot be read.
	 */
	public static CommitGraph read(InputStream fd, int changedPathsVersion)
			throws CommitGraphFormatException, IOException {
		return readFile(fd, changedPathsVersion);
	}

	private static CommitGraphV1 readFile(InputStream fd,
			int changedPathsVersion)
			throws CommitGraphFormatException, IOException {
		byte[] hdr = new byte[8];
		IO.readFully(fd, hdr, 0, hdr.length);

		int magic = NB.decodeInt32(hdr, 0);
		if (magic != COMMIT_GRAPH_MAGIC) {
			throw new CommitGraphFormatException(
					JGitText.get().notACommitGraph);
		}

		// Read the hash version (1 byte)
		// 1 => SHA-1
		// 2 => SHA-256 nonsupport now
		int hashVersion = hdr[5];
		if (hashVersion != 1) {
			throw new CommitGraphFormatException(
					JGitText.get().incorrectOBJECT_ID_LENGTH);
		}

		// Check commit-graph version
		int v = hdr[4];
		if (v != 1) {
			throw new CommitGraphFormatException(MessageFormat.format(
					JGitText.get().unsupportedCommitGraphVersion,
					Integer.valueOf(v)));
		}

		// Read the number of "chunkOffsets" (1 byte)
		int numberOfChunks = hdr[6];

		// Read the number of base graphs (1 byte)
		int baseGraphCount = hdr[7] & 0xff;

		byte[] lookupBuffer = new byte[CHUNK_LOOKUP_WIDTH
				* (numberOfChunks + 1)];
		IO.readFully(fd, lookupBuffer, 0, lookupBuffer.length);
		List<ChunkSegment> chunks = new ArrayList<>(numberOfChunks + 1);
		for (int i = 0; i <= numberOfChunks; i++) {
			// chunks[numberOfChunks] is just a marker, in order to record the
			// length of the last chunk.
			int id = NB.decodeInt32(lookupBuffer, i * 12);
			long offset = NB.decodeInt64(lookupBuffer, i * 12 + 4);
			chunks.add(new ChunkSegment(id, offset));
		}

		CommitGraphBuilder builder = CommitGraphBuilder.builder();
		builder.setBaseGraphCount(baseGraphCount);
		byte[] bloomFilterIndex = null;
		byte[] bloomFilterData = null;
		for (int i = 0; i < numberOfChunks; i++) {
			long chunkOffset = chunks.get(i).offset;
			int chunkId = chunks.get(i).id;
			long len = chunks.get(i + 1).offset - chunkOffset;

			if (len > Integer.MAX_VALUE - 8) { // http://stackoverflow.com/a/8381338
				throw new CommitGraphFormatException(
						JGitText.get().commitGraphFileIsTooLargeForJgit);
			}

			byte[] buffer = new byte[(int) len];
			IO.readFully(fd, buffer, 0, buffer.length);

			switch (chunkId) {
			case CHUNK_ID_OID_FANOUT:
				builder.addOidFanout(buffer);
				break;
			case CHUNK_ID_OID_LOOKUP:
				builder.addOidLookUp(buffer);
				break;
			case CHUNK_ID_COMMIT_DATA:
				builder.addCommitData(buffer);
				break;
			case CHUNK_ID_EXTRA_EDGE_LIST:
				builder.addExtraList(buffer);
				break;
			case CHUNK_ID_BASE_GRAPHS_LIST:
				builder.addBaseGraphs(buffer);
				break;
			case CHUNK_ID_BLOOM_FILTER_INDEX:
				if (bloomFilterIndex != null) {
					throw new CommitGraphFormatException(MessageFormat.format(
							JGitText.get().commitGraphChunkRepeated,
							Integer.toHexString(chunkId)));
				}
				bloomFilterIndex = buffer;
				break;
			case CHUNK_ID_BLOOM_FILTER_DATA:
				if (bloomFilterData != null) {
					throw new CommitGraphFormatException(MessageFormat.format(
							JGitText.get().commitGraphChunkRepeated,
							Integer.toHexString(chunkId)));
				}
				bloomFilterData = buffer;
				break;
			default:
				LOG.warn(MessageFormat.format(
						JGitText.get().commitGraphChunkUnknown,
						Integer.toHexString(chunkId)));
			}
		}

		// A file with v1 could be v1 or v2 depending who created it (cgit or
		// jgit). On top of that, JGit doesn't understand v1.
		// If caller explicitly wants v1, act like there are no bloom filters.
		if (changedPathsVersion == 0 || changedPathsVersion == 1) {
			return builder.build();
		}

		if (bloomFilterIndex != null && bloomFilterData != null) {
			if (bloomFilterData.length >= 4) {
				int fileBloomVersion = (int) NB.decodeUInt32(bloomFilterData,
						0);
				if (changedPathsVersion == -1
						|| changedPathsVersion == fileBloomVersion) {
					builder.addBloomFilterIndex(bloomFilterIndex);
					builder.addBloomFilterData(bloomFilterData);
				}
			}
		}
		return builder.build();
	}

	private static class ChunkSegment {
		final int id;

		final long offset;

		private ChunkSegment(int id, long offset) {
			this.id = id;
			this.offset = offset;
		}
	}
}
