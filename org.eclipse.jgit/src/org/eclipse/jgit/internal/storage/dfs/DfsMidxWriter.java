/*
 * Copyright (C) 2025, Google LLC.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.storage.dfs;

import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toMap;
import static org.eclipse.jgit.internal.storage.dfs.DfsObjDatabase.PackSource.GC;
import static org.eclipse.jgit.internal.storage.pack.PackExt.MULTI_PACK_INDEX;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.internal.revwalk.RefAdvancerWalk;
import org.eclipse.jgit.internal.storage.file.PackBitmapIndexBuilder;
import org.eclipse.jgit.internal.storage.midx.MultiPackIndexWriter;
import org.eclipse.jgit.internal.storage.midx.PackIndexMerger;
import org.eclipse.jgit.internal.storage.pack.ObjectToPack;
import org.eclipse.jgit.internal.storage.pack.PackBitmapCalculator;
import org.eclipse.jgit.internal.storage.pack.PackBitmapIndexWriter;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectIdOwnerMap;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.storage.pack.PackConfig;
import org.eclipse.jgit.util.Base64;

/**
 * Create a pack with a multipack index, setting the required fields in the
 * description.
 */
public class DfsMidxWriter {

	private DfsMidxWriter() {
	}

	/**
	 * Timing statistics collected during a single multipack index write.
	 *
	 * @param timeWritingMidx
	 *            time spent writing the multipack index file, in milliseconds
	 * @param timePreparingBitmaps
	 *            time spent preparing bitmap inputs, in milliseconds
	 * @param timeBuildingBitmaps
	 *            time spent calculating bitmaps, in milliseconds
	 * @param timeWritingBitmaps
	 *            time spent writing the bitmap index file, in milliseconds
	 */
	public record Stats(long timeWritingMidx, long timePreparingBitmaps,
			long timeBuildingBitmaps, long timeWritingBitmaps) {
	}

	private record BitmapStats(long timePreparing, long timeBuilding,
			long timeWriting) {
		private static final BitmapStats ZERO = new BitmapStats(0, 0, 0);
	}

	/**
	 * Create a pack with the multipack index
	 *
	 * @param pm
	 *            a progress monitor
	 * @param objdb
	 *            an object database
	 * @param packs
	 *            the packs to cover
	 * @param base
	 *            parent of this midx in the chain (if any).
	 * @param packConfig
	 *            pack config with parameter to build bitmaps. Null to disable
	 *            bitmaps.
	 * @return a pack (uncommitted) with the multipack index of the packs passed
	 *         as parameter.
	 * @throws IOException
	 *             an error opening the packs or writing the stream.
	 */
	public static DfsPackDescription writeMidx(ProgressMonitor pm,
			DfsObjDatabase objdb, List<DfsPackFile> packs,
			@Nullable DfsPackDescription base, @Nullable PackConfig packConfig)
			throws IOException {
		try (DfsReader ctx = objdb.newReader()) {
			PackIndexMerger.Builder dataBuilder = PackIndexMerger.builder();
			for (DfsPackFile pack : packs) {
				if (pack instanceof DfsPackFileMidx) {
					// toObjectsToPack assumes one packid per pack while
					// calculating midx offsets. We need to fix that before
					// accepting midx to build new midx.
					throw new IOException(
							"MIDX not supported to build new midx"); //$NON-NLS-1$
				}
				dataBuilder.addPack(pack.getPackDescription().getPackName(),
						pack.getPackIndex(ctx),
						offset -> pack.getObjectType(ctx, offset));
			}
			List<DfsPackDescription> packDescs = packs.stream()
					.map(DfsPackFile::getPackDescription).collect(toList());
			return writeMidx(pm, objdb, dataBuilder.build(), packDescs, base,
					packConfig);
		}
	}

	/**
	 * Create a pack with the multipack index from pre-merged index data
	 *
	 * @param pm
	 *            a progress monitor
	 * @param objdb
	 *            an object database
	 * @param data
	 *            merged pack index data
	 * @param packs
	 *            descriptions of the covered packs
	 * @param base
	 *            parent of this midx in the chain (if any).
	 * @param packConfig
	 *            pack config with parameter to build bitmaps. Null to disable
	 *            bitmaps.
	 * @return a pack (uncommitted) with the multipack index of the packs passed
	 *         as parameter.
	 * @throws IOException
	 *             an error writing the stream.
	 */
	public static DfsPackDescription writeMidx(ProgressMonitor pm,
			DfsObjDatabase objdb, PackIndexMerger data,
			List<DfsPackDescription> packs,
			@Nullable DfsPackDescription base, @Nullable PackConfig packConfig)
			throws IOException {
		byte[] checksum;

		DfsPackDescription midxPackDesc = objdb.newPack(GC);
		long writeMidxStart = System.currentTimeMillis();
		try (DfsOutputStream out = objdb.writeFile(midxPackDesc,
				MULTI_PACK_INDEX)) {
			MultiPackIndexWriter w = new MultiPackIndexWriter();
			MultiPackIndexWriter.Result result = w.write(pm, out, data);
			midxPackDesc.addFileExt(MULTI_PACK_INDEX);
			midxPackDesc.setFileSize(MULTI_PACK_INDEX, result.bytesWritten());
			midxPackDesc.setObjectCount(result.objectCount());
			checksum = Base64.decode(result.checksum());

			Map<String, DfsPackDescription> byName = packs.stream()
					.collect(toMap(DfsPackDescription::getPackName,
							Function.identity()));
			List<DfsPackDescription> coveredPacks = result.packNames().stream()
					.map(byName::get).collect(toList());
			midxPackDesc.setCoveredPacks(coveredPacks);
			if (base != null) {
				midxPackDesc.setMultiPackIndexBase(base);
			}
		}
		long timeWritingMidx = System.currentTimeMillis() - writeMidxStart;

		BitmapStats bitmapStats = BitmapStats.ZERO;
		// TODO(ifrade): At the moment we only support bitmaps on the base
		if (base == null && packConfig != null) {
			bitmapStats = createAndAttachBitmaps(objdb.getRepository(),
					midxPackDesc, checksum, data, packConfig);
		}
		midxPackDesc.setMidxStats(new Stats(timeWritingMidx,
				bitmapStats.timePreparing(), bitmapStats.timeBuilding(),
				bitmapStats.timeWriting()));

		return midxPackDesc;
	}

	private static BitmapStats createAndAttachBitmaps(DfsRepository db,
			DfsPackDescription desc, byte[] checksum, PackIndexMerger data,
			PackConfig cfg) throws IOException {
		long prepareStart = System.currentTimeMillis();
		// TODO(ifrade): Verify we duplicate the behaviour about tags of regular
		// bitmapping
		List<ObjectId> allHeads = db.getRefDatabase()
				.getRefsByPrefix(Constants.R_HEADS).stream()
				.map(r -> r.getObjectId()).filter(Objects::nonNull).toList();
		if (allHeads.isEmpty()) {
			return BitmapStats.ZERO;
		}

		try (DfsReader ctx = db.getObjectDatabase().newReader()) {
			ObjectIdOwnerMap<ObjectToPack> byId = new ObjectIdOwnerMap<>();
			List<ObjectToPack> otps = data
					.toObjectsToPack(NullProgressMonitor.INSTANCE, byId);

			RefAdvancerWalk adv = new RefAdvancerWalk(db,
					c -> byId.contains(c));
			Set<RevCommit> inPack = adv.advance(allHeads);

			PackBitmapIndexBuilder writeBitmaps = new PackBitmapIndexBuilder(
					otps);
			int commitCount = writeBitmaps.getCommits().cardinality();
			long buildStart = System.currentTimeMillis();
			long timePreparing = buildStart - prepareStart;

			PackBitmapCalculator calculator = new PackBitmapCalculator(cfg);
			// This will do ctx.getBitmapIndex() to reuse/copy previous bitmaps
			calculator.calculate(ctx, NullProgressMonitor.INSTANCE, commitCount,
					inPack, new HashSet<>(), writeBitmaps);
			long writeStart = System.currentTimeMillis();
			long timeBuilding = writeStart - buildStart;

			PackBitmapIndexWriter pbiWriter = db.getObjectDatabase()
					.getPackBitmapIndexWriter(desc);
			pbiWriter.write(writeBitmaps, checksum);
			long timeWriting = System.currentTimeMillis() - writeStart;

			return new BitmapStats(timePreparing, timeBuilding, timeWriting);
		}
	}

}
