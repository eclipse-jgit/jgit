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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.Iterator;

import org.eclipse.jgit.api.CherryPickCommand.Operation;
import org.eclipse.jgit.api.CherryPickResult.CherryPickStatus;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.WrongRepositoryStateException;
import org.eclipse.jgit.junit.RepositoryTestCase;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.RepositoryState;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.Test;

/**
 * Tests {@link CherryPickCommand.Operation} and {@link RevertCommand.Operation}
 * on cherry-picks and reverts that stopped because of conflicts.
 */
public class SequencerOperationTest extends RepositoryTestCase {

	private static final PersonIdent AUTHOR = new PersonIdent("Author",
			"author@example.com");

	@Test
	public void testCherryPickContinue() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB(),
					c.createC());
			writeTrashFile("a", "resolved\n");
			git.add().addFilepattern("a").call();

			CherryPickResult result = git.cherryPick()
					.setOperation(Operation.CONTINUE).call();

			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertEquals(3, result.getCherryPickedRefs().size());
			assertEquals(head(), result.getNewHead());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
			assertFalse(sequencerExists());
			assertEquals("resolved\n", read("a"));
			assertEquals("b\n", read("b"));
			assertEquals("c\n", read("c"));

			Iterator<RevCommit> log = git.log().call().iterator();
			assertEquals("create c", log.next().getFullMessage());
			assertEquals("create b", log.next().getFullMessage());
			RevCommit resolved = log.next();
			// the list of conflicts in MERGE_MSG must not end up in the commit
			assertEquals(c.conflictingA().getFullMessage(),
					resolved.getFullMessage());
			assertEquals(AUTHOR.getName(), resolved.getAuthorIdent().getName());
			assertEquals(AUTHOR.getEmailAddress(),
					resolved.getAuthorIdent().getEmailAddress());
			assertEquals(c.sideHead(), log.next());
		}
	}

	@Test
	public void testCherryPickContinueWithUnresolvedConflict()
			throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB());

			assertThrows(GitAPIException.class, () -> git.cherryPick()
					.setOperation(Operation.CONTINUE).call());

			assertEquals(c.sideHead(), head());
			assertTrue(sequencerExists());
			assertEquals(RepositoryState.CHERRY_PICKING,
					db.getRepositoryState());
		}
	}

	@Test
	public void testCherryPickContinueStopsAgain() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB(),
					c.secondConflictingA());
			writeTrashFile("a", "resolved\n");
			git.add().addFilepattern("a").call();

			CherryPickResult result = git.cherryPick()
					.setOperation(Operation.CONTINUE).call();
			assertEquals(CherryPickStatus.CONFLICTING, result.getStatus());
			assertTrue(sequencerExists());
			assertEquals(c.secondConflictingA(), db.readCherryPickHead());

			// HEAD moved by the continue, but the sequence is still at its
			// latest stop: abort must rewind to where the sequence started
			git.cherryPick().setOperation(Operation.ABORT).call();
			assertEquals(c.sideHead(), head());
			assertEquals("side\n", read("a"));
			assertFalse(new File(db.getWorkTree(), "b").exists());
			assertFalse(sequencerExists());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
		}
	}

	@Test
	public void testCherryPickContinueAfterUserCommitted() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB(),
					c.createC());
			writeTrashFile("a", "resolved\n");
			git.add().addFilepattern("a").call();
			RevCommit userCommit = git.commit().setMessage("user commit")
					.call();

			CherryPickResult result = git.cherryPick()
					.setOperation(Operation.CONTINUE).call();

			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertEquals(2, result.getCherryPickedRefs().size());
			assertFalse(sequencerExists());
			Iterator<RevCommit> log = git.log().call().iterator();
			assertEquals("create c", log.next().getFullMessage());
			assertEquals("create b", log.next().getFullMessage());
			assertEquals(userCommit, log.next());
		}
	}

	@Test
	public void testCherryPickContinueWithUncommittedChanges()
			throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB());
			writeTrashFile("a", "resolved\n");
			git.add().addFilepattern("a").call();
			git.commit().setMessage("user commit").call();
			writeTrashFile("d", "d\n");
			git.add().addFilepattern("d").call();

			assertThrows(WrongRepositoryStateException.class, () -> git
					.cherryPick().setOperation(Operation.CONTINUE).call());
			assertTrue(sequencerExists());
		}
	}

	@Test
	public void testCherryPickContinueWithoutChangesIsRefused()
			throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB());
			// resolve by keeping our side: nothing left to commit
			writeTrashFile("a", "side\n");
			git.add().addFilepattern("a").call();

			assertThrows(GitAPIException.class, () -> git.cherryPick()
					.setOperation(Operation.CONTINUE).call());

			// --skip is the way out
			CherryPickResult result = git.cherryPick()
					.setOperation(Operation.SKIP).call();
			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertEquals("b\n", read("b"));
			assertFalse(sequencerExists());
		}
	}

	@Test
	public void testCherryPickSkip() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB(),
					c.createC());

			CherryPickResult result = git.cherryPick()
					.setOperation(Operation.SKIP).call();

			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertEquals(2, result.getCherryPickedRefs().size());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
			assertFalse(sequencerExists());
			assertEquals("side\n", read("a"));
			Iterator<RevCommit> log = git.log().call().iterator();
			assertEquals("create c", log.next().getFullMessage());
			assertEquals("create b", log.next().getFullMessage());
			assertEquals(c.sideHead(), log.next());
		}
	}

	@Test
	public void testCherryPickContinueDropsFailedStep() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			writeTrashFile("a", "dirty\n");

			CherryPickResult result = git.cherryPick().include(c.createB())
					.include(c.conflictingA()).call();
			assertEquals(CherryPickStatus.FAILED, result.getStatus());
			assertTrue(sequencerExists());

			writeTrashFile("a", "side\n");
			result = git.cherryPick().setOperation(Operation.CONTINUE).call();

			// like native git, the commit whose pick failed is dropped
			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertFalse(sequencerExists());
			assertEquals("side\n", read("a"));
			Iterator<RevCommit> log = git.log().call().iterator();
			assertEquals("create b", log.next().getFullMessage());
			assertEquals(c.sideHead(), log.next());
		}
	}

	@Test
	public void testCherryPickSkipFailedStep() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			writeTrashFile("a", "dirty\n");
			CherryPickResult result = git.cherryPick().include(c.createB())
					.include(c.conflictingA()).call();
			assertEquals(CherryPickStatus.FAILED, result.getStatus());

			result = git.cherryPick().setOperation(Operation.SKIP).call();

			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertFalse(sequencerExists());
			assertEquals("dirty\n", read("a"));
			Iterator<RevCommit> log = git.log().call().iterator();
			assertEquals("create b", log.next().getFullMessage());
			assertEquals(c.sideHead(), log.next());
		}
	}

	@Test
	public void testCherryPickSkipAfterUserCommitted() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB());
			writeTrashFile("a", "resolved\n");
			git.add().addFilepattern("a").call();
			git.commit().setMessage("user commit").call();

			assertThrows(WrongRepositoryStateException.class,
					() -> git.cherryPick().setOperation(Operation.SKIP).call());
			assertTrue(sequencerExists());
		}
	}

	@Test
	public void testCherryPickSkipSingleCommit() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA());

			CherryPickResult result = git.cherryPick()
					.setOperation(Operation.SKIP).call();

			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertEquals(c.sideHead(), result.getNewHead());
			assertEquals("side\n", read("a"));
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
		}
	}

	@Test
	public void testCherryPickAbort() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.createB(), c.conflictingA(),
					c.createC());
			assertTrue(new File(db.getWorkTree(), "b").exists());

			CherryPickCommand abort = git.cherryPick()
					.setOperation(Operation.ABORT);
			CherryPickResult result = abort.call();

			assertFalse(abort.isHeadMovedOnAbort());
			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertEquals(c.sideHead(), result.getNewHead());
			assertEquals(c.sideHead(), head());
			assertEquals("side\n", read("a"));
			assertFalse(new File(db.getWorkTree(), "b").exists());
			assertFalse(sequencerExists());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
		}
	}

	@Test
	public void testCherryPickAbortAfterUserCommitted() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB());
			writeTrashFile("a", "resolved\n");
			git.add().addFilepattern("a").call();
			RevCommit userCommit = git.commit().setMessage("user commit")
					.call();

			CherryPickCommand abort = git.cherryPick()
					.setOperation(Operation.ABORT);
			abort.call();

			// HEAD was moved by the user: keep it, just end the sequence
			assertTrue(abort.isHeadMovedOnAbort());
			assertEquals(userCommit, head());
			assertEquals("resolved\n", read("a"));
			assertFalse(sequencerExists());
		}
	}

	@Test
	public void testCherryPickAbortSingleCommit() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA());

			git.cherryPick().setOperation(Operation.ABORT).call();

			assertEquals(c.sideHead(), head());
			assertEquals("side\n", read("a"));
			assertNull(db.readCherryPickHead());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
		}
	}

	@Test
	public void testCherryPickQuit() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.createB(), c.conflictingA(),
					c.createC());
			ObjectId stoppedAt = head();

			CherryPickResult result = git.cherryPick()
					.setOperation(Operation.QUIT).call();

			assertEquals(stoppedAt, result.getNewHead());
			assertEquals(stoppedAt, head());
			assertFalse(sequencerExists());
			assertNull(db.readCherryPickHead());
			assertNull(db.readMergeCommitMsg());
			// the conflict is left in the working tree
			assertTrue(read("a").startsWith("<<<<<<<"));
		}
	}

	@Test
	public void testCherryPickContinueSingleCommit() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA());
			writeTrashFile("a", "resolved\n");
			git.add().addFilepattern("a").call();

			CherryPickResult result = git.cherryPick()
					.setOperation(Operation.CONTINUE).call();

			assertEquals(CherryPickStatus.OK, result.getStatus());
			assertEquals(1, result.getCherryPickedRefs().size());
			RevCommit newHead = result.getNewHead();
			assertEquals(head(), newHead);
			assertEquals(c.conflictingA().getFullMessage(),
					newHead.getFullMessage());
			assertEquals(AUTHOR.getName(), newHead.getAuthorIdent().getName());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
		}
	}

	@Test
	public void testCherryPickOperationWithoutCherryPickInProgress()
			throws Exception {
		try (Git git = new Git(db)) {
			prepareCherryPick(git);
			assertThrows(WrongRepositoryStateException.class, () -> git
					.cherryPick().setOperation(Operation.CONTINUE).call());
			assertThrows(WrongRepositoryStateException.class,
					() -> git.cherryPick().setOperation(Operation.SKIP).call());
			assertThrows(WrongRepositoryStateException.class, () -> git
					.cherryPick().setOperation(Operation.ABORT).call());
			// --quit never fails
			git.cherryPick().setOperation(Operation.QUIT).call();
		}
	}

	@Test
	public void testCherryPickOperationWithCommits() throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			assertThrows(JGitInternalException.class,
					() -> git.cherryPick().include(c.createB())
							.setOperation(CherryPickCommand.Operation.ABORT)
							.call());
		}
	}

	@Test
	public void testCherryPickAndRevertDoNotContinueEachOther()
			throws Exception {
		try (Git git = new Git(db)) {
			CherryPickCommits c = prepareCherryPick(git);
			pickAndAssertConflict(git, c.conflictingA(), c.createB());
			writeTrashFile("a", "resolved\n");
			git.add().addFilepattern("a").call();

			assertThrows(WrongRepositoryStateException.class, () -> git.revert()
					.setOperation(RevertCommand.Operation.CONTINUE).call());
			assertThrows(WrongRepositoryStateException.class, () -> git.revert()
					.setOperation(RevertCommand.Operation.SKIP).call());

			// --abort and --quit work for either
			git.revert().setOperation(RevertCommand.Operation.ABORT).call();
			assertEquals(c.sideHead(), head());
			assertFalse(sequencerExists());
		}
	}

	@Test
	public void testRevertContinue() throws Exception {
		try (Git git = new Git(db)) {
			RevertCommits c = prepareRevert(git);
			// reverting "second" conflicts with "third"
			revertAndAssertConflict(git, c.second(), c.addB());
			writeTrashFile("a", "first\n");
			git.add().addFilepattern("a").call();

			RevertCommand cont = git.revert()
					.setOperation(RevertCommand.Operation.CONTINUE);
			RevCommit newHead = cont.call();

			assertNotNull(newHead);
			assertEquals(head(), newHead);
			assertEquals(2, cont.getRevertedRefs().size());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
			assertFalse(sequencerExists());
			assertEquals("first\n", read("a"));
			assertFalse(new File(db.getWorkTree(), "b").exists());

			Iterator<RevCommit> log = git.log().call().iterator();
			assertEquals("Revert \"add b\"", log.next().getShortMessage());
			assertEquals(
					"Revert \"second\"\n\nThis reverts commit "
							+ c.second().name() + ".\n",
					log.next().getFullMessage());
			assertEquals(c.third(), log.next());
		}
	}

	@Test
	public void testRevertSkip() throws Exception {
		try (Git git = new Git(db)) {
			RevertCommits c = prepareRevert(git);
			revertAndAssertConflict(git, c.second(), c.addB());

			RevertCommand skip = git.revert()
					.setOperation(RevertCommand.Operation.SKIP);
			RevCommit newHead = skip.call();

			assertNotNull(newHead);
			assertEquals(1, skip.getRevertedRefs().size());
			assertEquals("third\n", read("a"));
			assertFalse(new File(db.getWorkTree(), "b").exists());
			assertFalse(sequencerExists());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
			Iterator<RevCommit> log = git.log().call().iterator();
			assertEquals("Revert \"add b\"", log.next().getShortMessage());
			assertEquals(c.third(), log.next());
		}
	}

	@Test
	public void testRevertAbort() throws Exception {
		try (Git git = new Git(db)) {
			RevertCommits c = prepareRevert(git);
			revertAndAssertConflict(git, c.addB(), c.second());
			assertFalse(new File(db.getWorkTree(), "b").exists());

			RevCommit newHead = git.revert()
					.setOperation(RevertCommand.Operation.ABORT).call();

			assertEquals(c.third(), newHead);
			assertEquals(c.third(), head());
			assertEquals("third\n", read("a"));
			assertEquals("b\n", read("b"));
			assertFalse(sequencerExists());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
		}
	}

	@Test
	public void testRevertQuit() throws Exception {
		try (Git git = new Git(db)) {
			RevertCommits c = prepareRevert(git);
			revertAndAssertConflict(git, c.addB(), c.second());
			ObjectId stoppedAt = head();

			git.revert().setOperation(RevertCommand.Operation.QUIT).call();

			assertEquals(stoppedAt, head());
			assertFalse(sequencerExists());
			assertNull(db.readRevertHead());
			assertTrue(read("a").startsWith("<<<<<<<"));
		}
	}

	@Test
	public void testRevertContinueSingleCommit() throws Exception {
		try (Git git = new Git(db)) {
			RevertCommits c = prepareRevert(git);
			revertAndAssertConflict(git, c.second());
			writeTrashFile("a", "first\n");
			git.add().addFilepattern("a").call();

			RevertCommand cont = git.revert()
					.setOperation(RevertCommand.Operation.CONTINUE);
			RevCommit newHead = cont.call();

			assertEquals(head(), newHead);
			assertEquals("Revert \"second\"", newHead.getShortMessage());
			assertEquals(1, cont.getRevertedRefs().size());
			assertEquals(RepositoryState.SAFE, db.getRepositoryState());
		}
	}

	@Test
	public void testRevertOperationWithoutRevertInProgress() throws Exception {
		try (Git git = new Git(db)) {
			prepareRevert(git);
			assertThrows(WrongRepositoryStateException.class, () -> git.revert()
					.setOperation(RevertCommand.Operation.CONTINUE).call());
			assertThrows(WrongRepositoryStateException.class, () -> git.revert()
					.setOperation(RevertCommand.Operation.SKIP).call());
		}
	}

	/**
	 * master: base (a) - conflictingA - createB - createC - secondConflictingA
	 * <br>
	 * side: base - sideHead (a changed as well), checked out
	 */
	private CherryPickCommits prepareCherryPick(Git git) throws Exception {
		writeTrashFile("a", "base\n");
		git.add().addFilepattern("a").call();
		RevCommit base = git.commit().setMessage("create a").call();

		writeTrashFile("a", "master\n");
		git.add().addFilepattern("a").call();
		RevCommit conflictingA = git.commit().setAuthor(AUTHOR)
				.setMessage("change a on master\n\nwith a body\n").call();

		writeTrashFile("b", "b\n");
		git.add().addFilepattern("b").call();
		RevCommit createB = git.commit().setMessage("create b").call();

		writeTrashFile("c", "c\n");
		git.add().addFilepattern("c").call();
		RevCommit createC = git.commit().setMessage("create c").call();

		writeTrashFile("a", "master again\n");
		git.add().addFilepattern("a").call();
		RevCommit secondConflictingA = git.commit().setMessage("change a again")
				.call();

		git.branchCreate().setName("side").setStartPoint(base).call();
		checkoutBranch("refs/heads/side");
		writeTrashFile("a", "side\n");
		git.add().addFilepattern("a").call();
		RevCommit sideHead = git.commit().setMessage("change a on side").call();
		return new CherryPickCommits(conflictingA, createB, createC,
				secondConflictingA, sideHead);
	}

	private record CherryPickCommits(RevCommit conflictingA, RevCommit createB,
			RevCommit createC, RevCommit secondConflictingA,
			RevCommit sideHead) {
		// only data
	}

	private CherryPickResult pickAndAssertConflict(Git git,
			RevCommit... commits) throws GitAPIException {
		CherryPickCommand pick = git.cherryPick();
		for (RevCommit c : commits) {
			pick.include(c);
		}
		CherryPickResult result = pick.call();
		assertEquals(CherryPickStatus.CONFLICTING, result.getStatus());
		assertEquals(RepositoryState.CHERRY_PICKING, db.getRepositoryState());
		return result;
	}

	/**
	 * a: first - second - third, b added in between. HEAD at "third".
	 */
	private RevertCommits prepareRevert(Git git) throws Exception {
		writeTrashFile("a", "first\n");
		git.add().addFilepattern("a").call();
		git.commit().setMessage("first").call();

		writeTrashFile("b", "b\n");
		git.add().addFilepattern("b").call();
		RevCommit addB = git.commit().setMessage("add b").call();

		writeTrashFile("a", "second\n");
		git.add().addFilepattern("a").call();
		RevCommit second = git.commit().setMessage("second").call();

		writeTrashFile("a", "third\n");
		git.add().addFilepattern("a").call();
		RevCommit third = git.commit().setMessage("third").call();
		return new RevertCommits(addB, second, third);
	}

	private record RevertCommits(RevCommit addB, RevCommit second,
			RevCommit third) {
		// only data
	}

	private RevertCommand revertAndAssertConflict(Git git, RevCommit... commits)
			throws GitAPIException {
		RevertCommand revert = git.revert();
		for (RevCommit c : commits) {
			revert.include(c);
		}
		assertNull(revert.call());
		assertEquals(RepositoryState.REVERTING, db.getRepositoryState());
		return revert;
	}

	private boolean sequencerExists() {
		return new File(db.getDirectory(), Constants.SEQUENCER_DIR).exists();
	}

	private ObjectId head() throws Exception {
		return db.resolve(Constants.HEAD);
	}
}
