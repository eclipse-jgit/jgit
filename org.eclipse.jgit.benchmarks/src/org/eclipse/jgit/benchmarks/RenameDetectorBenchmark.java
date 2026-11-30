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
package org.eclipse.jgit.benchmarks;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.eclipse.jgit.diff.DiffConfig;
import org.eclipse.jgit.diff.DiffConfig.RenameAlgorithm;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffEntry.ChangeType;
import org.eclipse.jgit.diff.RenameDetector;
import org.eclipse.jgit.internal.storage.dfs.DfsRepositoryDescription;
import org.eclipse.jgit.internal.storage.dfs.InMemoryRepository;
import org.eclipse.jgit.junit.TestRepository;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.RunnerException;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;

/**
 * Compares the rename detection algorithms on a commit renaming many slightly
 * edited files.
 */
@State(Scope.Thread)
public class RenameDetectorBenchmark {

	/** Kind of change applied to every file of the commit. */
	public enum Change {
		/** Files are moved to another directory, keeping their basename. */
		MOVE,

		/** Files are moved to another directory and get a new basename. */
		RENAME
	}

	@State(Scope.Benchmark)
	public static class BenchmarkState {

		@Param({ "MATRIX", "BASENAME" })
		RenameAlgorithm algorithm;

		@Param({ "MOVE", "RENAME" })
		Change change;

		@Param({ "100", "1000" })
		int numFiles;

		@Param({ "50" })
		int numLines;

		InMemoryRepository repo;

		ObjectReader reader;

		DiffConfig diffConfig;

		RevCommit oldCommit;

		RevCommit newCommit;

		List<DiffEntry> changes;

		@Setup
		public void setupBenchmark() throws Exception {
			repo = new InMemoryRepository(
					new DfsRepositoryDescription("rename-benchmark"));
			diffConfig = repo.getConfig().get(DiffConfig.KEY);
			try (TestRepository<InMemoryRepository> git = new TestRepository<>(
					repo)) {
				TestRepository<InMemoryRepository>.CommitBuilder before = git
						.commit();
				TestRepository<InMemoryRepository>.CommitBuilder after = git
						.commit();
				for (int i = 0; i < numFiles; i++) {
					String dir = "dir" + (i % 10) + "/";
					before.add("old/" + dir + "File" + i + ".java",
							content(i, false));
					after.add("new/" + dir + newName(i), content(i, true));
				}
				oldCommit = before.create();
				newCommit = after.create();
			}
			reader = repo.newObjectReader();
			scanChanges();

			System.out.println();
			System.out.println("Preparing test");
			System.out.println("- algorithm: \t" + algorithm);
			System.out.println("- change: \t" + change);
			System.out.println("- files: \t" + numFiles);
			System.out.println("- renames: \t" + countRenames(detect(this)));
		}

		private String newName(int i) {
			if (change == Change.MOVE)
				return "File" + i + ".java";
			return "Renamed" + i + ".java";
		}

		private String content(int file, boolean edited) {
			StringBuilder b = new StringBuilder();
			for (int line = 0; line < numLines; line++) {
				// Change one line out of ten so that no rename is exact.
				if (edited && line % 10 == 0)
					b.append("edited ");
				b.append("file ").append(file).append(" line ").append(line)
						.append('\n');
			}
			return b.toString();
		}

		/**
		 * Rename detection modifies the entries it is given, scan them again
		 * before each invocation.
		 *
		 * @throws IOException
		 *             if the trees cannot be read
		 */
		@Setup(Level.Invocation)
		public void scanChanges() throws IOException {
			try (TreeWalk tw = new TreeWalk(reader)) {
				tw.setRecursive(true);
				tw.addTree(oldCommit.getTree());
				tw.addTree(newCommit.getTree());
				changes = DiffEntry.scan(tw);
			}
		}

		@TearDown
		public void teardown() {
			reader.close();
			repo.close();
		}
	}

	static List<DiffEntry> detect(BenchmarkState state) throws IOException {
		RenameDetector rd = new RenameDetector(state.reader,
				state.diffConfig);
		rd.setRenameAlgorithm(state.algorithm);
		// Don't let the limit skip the work being measured.
		rd.setRenameLimit(0);
		rd.addAll(state.changes);
		return rd.compute();
	}

	static long countRenames(List<DiffEntry> entries) {
		return entries.stream()
				.filter(e -> e.getChangeType() == ChangeType.RENAME).count();
	}

	@Benchmark
	@BenchmarkMode({ Mode.AverageTime })
	@OutputTimeUnit(TimeUnit.MILLISECONDS)
	@Warmup(iterations = 2, time = 2, timeUnit = TimeUnit.SECONDS)
	@Measurement(iterations = 3, time = 2, timeUnit = TimeUnit.SECONDS)
	@Fork(1)
	public void testRenameDetection(Blackhole blackhole, BenchmarkState state)
			throws IOException {
		blackhole.consume(detect(state));
	}

	public static void main(String[] args) throws RunnerException {
		Options opt = new OptionsBuilder()
				.include(RenameDetectorBenchmark.class.getSimpleName())
				// .addProfiler(StackProfiler.class)
				// .addProfiler(GCProfiler.class)
				.forks(1).jvmArgs("-ea").build();
		new Runner(opt).run();
	}
}
