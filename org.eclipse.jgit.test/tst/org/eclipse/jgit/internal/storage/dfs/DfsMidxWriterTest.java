/*
 * Copyright (C) 2026, Google LLC.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.internal.storage.dfs;

import static org.eclipse.jgit.internal.storage.pack.PackExt.BITMAP_INDEX;
import static org.eclipse.jgit.internal.storage.pack.PackExt.MULTI_PACK_INDEX;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.internal.storage.midx.PackIndexMerger;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.storage.pack.PackConfig;
import org.junit.Test;

public class DfsMidxWriterTest {

	@Test
	public void writeMidx_withBitmaps_recordsStats() throws Exception {
		InMemoryRepository db = new InMemoryRepository(
				new DfsRepositoryDescription("midx_stats_bitmaps"));
		MidxTestUtils.writeCommitChain(db, "refs/heads/main", 5);

		DfsObjDatabase odb = db.getObjectDatabase();
		PackConfig packConfig = new PackConfig(db);
		DfsPackDescription desc = DfsMidxWriter.writeMidx(
				NullProgressMonitor.INSTANCE, odb,
				Arrays.asList(odb.getPacks()), null, packConfig);

		assertTrue(desc.hasFileExt(MULTI_PACK_INDEX));
		assertTrue(desc.hasFileExt(BITMAP_INDEX));
		DfsMidxWriter.Stats stats = desc.getMidxStats();
		assertNotNull(stats);
		assertTrue(stats.timeWritingMidx() >= 0);
		assertTrue(stats.timePreparingBitmaps() >= 0);
		assertTrue(stats.timeBuildingBitmaps() >= 0);
		assertTrue(stats.timeWritingBitmaps() >= 0);
	}

	@Test
	public void writeMidx_preMergedData_recordsStats() throws Exception {
		InMemoryRepository db = new InMemoryRepository(
				new DfsRepositoryDescription("midx_stats_premerged"));
		MidxTestUtils.writeCommitChain(db, "refs/heads/main", 5);

		DfsObjDatabase odb = db.getObjectDatabase();
		DfsPackFile[] packs = odb.getPacks();
		DfsPackDescription desc;
		try (DfsReader ctx = odb.newReader()) {
			PackIndexMerger.Builder builder = PackIndexMerger.builder();
			for (DfsPackFile pack : packs) {
				builder.addPack(pack.getPackDescription().getPackName(),
						pack.getPackIndex(ctx),
						offset -> pack.getObjectType(ctx, offset));
			}
			List<DfsPackDescription> packDescs = Arrays.stream(packs)
					.map(DfsPackFile::getPackDescription).toList();
			desc = DfsMidxWriter.writeMidx(NullProgressMonitor.INSTANCE, odb,
					builder.build(), packDescs, null, new PackConfig(db));
		}

		assertTrue(desc.hasFileExt(MULTI_PACK_INDEX));
		assertTrue(desc.hasFileExt(BITMAP_INDEX));
		DfsMidxWriter.Stats stats = desc.getMidxStats();
		assertNotNull(stats);
		assertTrue(stats.timeWritingMidx() >= 0);
		assertTrue(stats.timePreparingBitmaps() >= 0);
		assertTrue(stats.timeBuildingBitmaps() >= 0);
		assertTrue(stats.timeWritingBitmaps() >= 0);
	}

	@Test
	public void writeMidx_nullPackConfig_zeroBitmapStats() throws Exception {
		InMemoryRepository db = new InMemoryRepository(
				new DfsRepositoryDescription("midx_stats_no_packconfig"));
		MidxTestUtils.writeCommitChain(db, "refs/heads/main", 5);

		DfsObjDatabase odb = db.getObjectDatabase();
		DfsPackDescription desc = DfsMidxWriter.writeMidx(
				NullProgressMonitor.INSTANCE, odb,
				Arrays.asList(odb.getPacks()), null, null);

		assertTrue(desc.hasFileExt(MULTI_PACK_INDEX));
		assertFalse(desc.hasFileExt(BITMAP_INDEX));
		DfsMidxWriter.Stats stats = desc.getMidxStats();
		assertNotNull(stats);
		assertTrue(stats.timeWritingMidx() >= 0);
		assertEquals(0, stats.timePreparingBitmaps());
		assertEquals(0, stats.timeBuildingBitmaps());
		assertEquals(0, stats.timeWritingBitmaps());
	}

	@Test
	public void writeMidx_withBase_zeroBitmapStats() throws Exception {
		InMemoryRepository db = new InMemoryRepository(
				new DfsRepositoryDescription("midx_stats_with_base"));
		MidxTestUtils.writeCommitChain(db, "refs/heads/main", 3);

		DfsObjDatabase odb = db.getObjectDatabase();
		PackConfig packConfig = new PackConfig(db);
		List<DfsPackFile> basePacks = Arrays.asList(odb.getPacks());
		DfsPackDescription baseDesc = DfsMidxWriter.writeMidx(
				NullProgressMonitor.INSTANCE, odb, basePacks, null, packConfig);
		odb.commitPack(List.of(baseDesc), null);

		MidxTestUtils.writeCommitChain(db, "refs/heads/dev", 3);
		List<DfsPackFile> newPacks = Arrays.stream(odb.getPacks())
				.filter(p -> !(p instanceof DfsPackFileMidx)
						&& !basePacks.contains(p))
				.toList();

		DfsPackDescription tipDesc = DfsMidxWriter.writeMidx(
				NullProgressMonitor.INSTANCE, odb, newPacks, baseDesc,
				packConfig);

		assertTrue(tipDesc.hasFileExt(MULTI_PACK_INDEX));
		assertFalse(tipDesc.hasFileExt(BITMAP_INDEX));
		DfsMidxWriter.Stats stats = tipDesc.getMidxStats();
		assertNotNull(stats);
		assertTrue(stats.timeWritingMidx() >= 0);
		assertEquals(0, stats.timePreparingBitmaps());
		assertEquals(0, stats.timeBuildingBitmaps());
		assertEquals(0, stats.timeWritingBitmaps());
	}

	@Test
	public void writeMidx_noHeads_zeroBitmapStats() throws Exception {
		InMemoryRepository db = new InMemoryRepository(
				new DfsRepositoryDescription("midx_stats_no_heads"));
		MidxTestUtils.writePackWithBlob(db, "blob content");

		DfsObjDatabase odb = db.getObjectDatabase();
		DfsPackDescription desc = DfsMidxWriter.writeMidx(
				NullProgressMonitor.INSTANCE, odb,
				Arrays.asList(odb.getPacks()), null, new PackConfig(db));

		assertTrue(desc.hasFileExt(MULTI_PACK_INDEX));
		assertFalse(desc.hasFileExt(BITMAP_INDEX));
		DfsMidxWriter.Stats stats = desc.getMidxStats();
		assertNotNull(stats);
		assertTrue(stats.timeWritingMidx() >= 0);
		assertEquals(0, stats.timePreparingBitmaps());
		assertEquals(0, stats.timeBuildingBitmaps());
		assertEquals(0, stats.timeWritingBitmaps());
	}

	@Test
	public void writeMidx_reportsProgressDuringBitmapCreation()
			throws Exception {
		InMemoryRepository db = new InMemoryRepository(
				new DfsRepositoryDescription("midx_bitmap_progress"));
		MidxTestUtils.writeCommitChain(db, "refs/heads/main", 5);

		RecordingProgressMonitor pm = new RecordingProgressMonitor();
		DfsObjDatabase odb = db.getObjectDatabase();
		DfsMidxWriter.writeMidx(pm, odb, Arrays.asList(odb.getPacks()), null,
				new PackConfig(db));

		assertTrue(pm.tasks.contains("Writing midx chunks"));
		assertTrue(pm.tasks.contains("Converting midx to ObjectsToPack"));
		assertTrue(pm.tasks.contains(JGitText.get().buildingBitmaps));
		assertEquals(pm.tasks.size(), pm.endedTasks);
		assertTrue(pm.totalUpdates > 0);
	}

	private static final class RecordingProgressMonitor
			implements ProgressMonitor {
		final List<String> tasks = new ArrayList<>();
		int endedTasks;
		int totalUpdates;

		@Override
		public void start(int totalTasks) {
			// no-op
		}

		@Override
		public void beginTask(String title, int totalWork) {
			tasks.add(title);
		}

		@Override
		public void update(int completed) {
			totalUpdates += completed;
		}

		@Override
		public void endTask() {
			endedTasks++;
		}

		@Override
		public boolean isCancelled() {
			return false;
		}

		@Override
		public void showDuration(boolean enabled) {
			// no-op
		}
	}
}
