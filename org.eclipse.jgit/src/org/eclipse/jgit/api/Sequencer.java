/*
 * Copyright (c) 2026 Vector Informatik GmbH and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.api;

import java.io.IOException;
import java.util.List;

import org.eclipse.jgit.api.ResetCommand.ResetType;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.NoHeadException;
import org.eclipse.jgit.api.errors.WrongRepositoryStateException;
import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheIterator;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.TreeFilter;

/**
 * The parts of {@code --continue}, {@code --skip}, {@code --abort} and
 * {@code --quit} that {@link CherryPickCommand} and {@link RevertCommand}
 * share. The behavior follows native Git's {@code sequencer.c} so that a
 * sequence can be started by one implementation and finished by the other.
 */
final class Sequencer {

	private Sequencer() {
		// no instances
	}

	/**
	 * Aborts the cherry-pick or revert in progress.
	 * <p>
	 * Without sequencer state (a single-commit cherry-pick or revert that
	 * stopped), the index and working tree are reset to HEAD. Otherwise HEAD,
	 * index and working tree are reset to the HEAD the sequence started from,
	 * unless HEAD has been moved since the sequence stopped: then HEAD is left
	 * alone. The sequencer state is removed in both cases.
	 *
	 * @param repo
	 *            the repository
	 * @return {@code false} if HEAD was left alone because it had been moved
	 *         since the sequence stopped, {@code true} otherwise
	 * @throws GitAPIException
	 *             if nothing is in progress, or the reset fails
	 * @throws IOException
	 *             if the sequencer state cannot be read or removed
	 */
	static boolean abort(Repository repo) throws GitAPIException, IOException {
		ObjectId originalHead = SequencerState.readHead(repo);
		if (originalHead == null) {
			if (repo.readCherryPickHead() == null
					&& repo.readRevertHead() == null) {
				throw new WrongRepositoryStateException(
						JGitText.get().noCherryPickOrRevertInProgress);
			}
			if (repo.resolve(Constants.HEAD) == null) {
				throw new NoHeadException(JGitText
						.get().commitOnRepoWithoutHEADCurrentlyNotSupported);
			}
			new ResetCommand(repo).setMode(ResetType.MERGE)
					.setRef(Constants.HEAD).call();
			return true;
		}
		boolean rewind = isRollbackSafe(repo);
		if (rewind) {
			new ResetCommand(repo).setMode(ResetType.MERGE)
					.setRef(originalHead.name()).call();
		}
		SequencerState.end(repo);
		return rewind;
	}

	/**
	 * Forgets about the cherry-pick or revert in progress: removes the
	 * sequencer state, {@code CHERRY_PICK_HEAD}, {@code REVERT_HEAD} and
	 * {@code MERGE_MSG}, but keeps HEAD, index and working tree as they are.
	 *
	 * @param repo
	 *            the repository
	 * @throws IOException
	 *             if the state cannot be removed
	 */
	static void quit(Repository repo) throws IOException {
		SequencerState.end(repo);
		repo.writeCherryPickHead(null);
		repo.writeRevertHead(null);
		repo.writeMergeCommitMsg(null);
	}

	/**
	 * Tells whether HEAD still points to the commit recorded in the
	 * {@code abort-safety} file, i.e. whether nobody committed since the
	 * sequence stopped.
	 *
	 * @param repo
	 *            the repository
	 * @return {@code true} if it is safe to rewind HEAD
	 * @throws IOException
	 *             if the state cannot be read
	 */
	static boolean isRollbackSafe(Repository repo) throws IOException {
		ObjectId expected = SequencerState.readAbortSafety(repo);
		ObjectId actual = repo.resolve(Constants.HEAD);
		if (expected == null || actual == null) {
			return expected == actual;
		}
		return AnyObjectId.isEqual(expected, actual);
	}

	/**
	 * Checks that all lines of the {@code todo} file are of the given action.
	 * Refuses to continue a revert with {@code cherry-pick} and vice versa.
	 *
	 * @param todo
	 *            the lines of the {@code todo} file
	 * @param expected
	 *            the action of the command that wants to continue
	 * @throws WrongRepositoryStateException
	 *             if a line has another action
	 */
	static void checkAction(List<SequencerState.TodoLine> todo,
			SequencerState.Action expected)
			throws WrongRepositoryStateException {
		for (SequencerState.TodoLine line : todo) {
			if (line.action != expected) {
				throw new WrongRepositoryStateException(
						expected == SequencerState.Action.PICK
								? JGitText.get().cannotCherryPickDuringRevert
								: JGitText.get().cannotRevertDuringCherryPick);
			}
		}
	}

	/**
	 * Fails if the index has changes against HEAD.
	 *
	 * @param repo
	 *            the repository
	 * @param head
	 *            the commit HEAD points to
	 * @throws WrongRepositoryStateException
	 *             if the index differs from HEAD
	 * @throws IOException
	 *             if the index cannot be read
	 */
	static void checkIndexMatchesHead(Repository repo, RevCommit head)
			throws WrongRepositoryStateException, IOException {
		DirCache dc = repo.readDirCache();
		boolean differs = dc.hasUnmergedPaths();
		if (!differs) {
			try (TreeWalk tw = new TreeWalk(repo)) {
				tw.setRecursive(true);
				tw.addTree(head.getTree());
				tw.addTree(new DirCacheIterator(dc));
				tw.setFilter(TreeFilter.ANY_DIFF);
				differs = tw.next();
			}
		}
		if (differs) {
			throw new WrongRepositoryStateException(
					JGitText.get().cannotContinueWithUncommittedChanges);
		}
	}
}
