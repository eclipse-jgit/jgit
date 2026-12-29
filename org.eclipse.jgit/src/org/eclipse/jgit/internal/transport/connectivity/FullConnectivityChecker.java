/*
 * Copyright (c) 2019, Google LLC  and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.transport.connectivity;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import org.eclipse.jgit.errors.MissingObjectException;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.lib.BitmapIndex;
import org.eclipse.jgit.lib.BitmapIndex.BitmapBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectIdSubclassMap;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.revwalk.BitmapWalker;
import org.eclipse.jgit.revwalk.ObjectWalk;
import org.eclipse.jgit.revwalk.RevBlob;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevFlag;
import org.eclipse.jgit.revwalk.RevObject;
import org.eclipse.jgit.revwalk.RevSort;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.transport.ConnectivityChecker;
import org.eclipse.jgit.transport.ReceiveCommand;
import org.eclipse.jgit.transport.ReceiveCommand.Result;

/**
 * A connectivity checker that uses the entire reference database to perform
 * reachability checks when checking the connectivity of objects. If
 * info.isCheckObjects() is set it will also check that objects referenced by
 * deltas are either provided or reachable as well.
 */
public final class FullConnectivityChecker implements ConnectivityChecker {
	/**
	 * Limit for commits and other objects to visit when searching the history
	 * of the haves without bitmaps.
	 */
	private static final int MAX_OBJECTS_WITHOUT_BITMAPS = 1 << 18;

	/**
	 * Limit for commits and other objects to visit in addition to those covered
	 * by bitmaps. GC doesn't create bitmaps for refs outside of refs/heads and
	 * refs/tags, e.g. notes, and their history can be long.
	 */
	private static final int MAX_OBJECTS_BEYOND_BITMAPS = 1 << 16;

	@Override
	public void checkConnectivity(ConnectivityCheckInfo connectivityCheckInfo,
			Set<ObjectId> haves, ProgressMonitor pm)
			throws MissingObjectException, IOException {
		pm.beginTask(JGitText.get().countingObjects,
				ProgressMonitor.UNKNOWN);
		try (ObjectWalk ow = new ObjectWalk(connectivityCheckInfo.getRepository())) {
			if (!markStartAndKnownNodes(connectivityCheckInfo, ow, haves,
					pm)) {
				return;
			}
			Set<ObjectId> parents = new HashSet<>();
			checkCommitTree(connectivityCheckInfo, ow, parents, pm);
			Set<RevObject> unknown = checkObjects(connectivityCheckInfo, ow,
					pm);
			if (!unknown.isEmpty()) {
				checkHistory(connectivityCheckInfo, ow.getObjectReader(),
						unknown, parents, haves, pm);
			}
		} finally {
			pm.endTask();
		}
	}

	/**
	 * @param connectivityCheckInfo
	 *            Source for connectivity check.
	 * @param ow
	 *            Walk which can also check blobs.
	 * @param haves
	 *            Set of references known for client.
	 * @param pm
	 *            Monitor to publish progress to.
	 * @return true if at least one new node was marked.
	 * @throws IOException
	 *             an error occurred during connectivity checking.
	 */
	private boolean markStartAndKnownNodes(
			ConnectivityCheckInfo connectivityCheckInfo,
			ObjectWalk ow,
			Set<ObjectId> haves, ProgressMonitor pm)
			throws IOException {
		if (connectivityCheckInfo.isCheckObjects()) {
			ow.sort(RevSort.TOPO);
		}
		boolean hasInteresting = false;

		for (ReceiveCommand cmd : connectivityCheckInfo.getCommands()) {
			if (cmd.getResult() != Result.NOT_ATTEMPTED) {
				continue;
			}
			if (cmd.getType() == ReceiveCommand.Type.DELETE) {
				continue;
			}
			if (haves.contains(cmd.getNewId())) {
				continue;
			}
			ow.markStart(ow.parseAny(cmd.getNewId()));
			pm.update(1);
			hasInteresting = true;
		}
		if (!hasInteresting) {
			return false;
		}
		for (ObjectId have : haves) {
			ow.markUninteresting(ow.parseAny(have));
			pm.update(1);
		}
		return true;
	}

	/**
	 * @param connectivityCheckInfo
	 *            Source for connectivity check.
	 * @param ow
	 *            Walk which can also check blobs.
	 * @param parents
	 *            Receives parents of new commits which are reachable from
	 *            haves.
	 * @param pm
	 *            Monitor to publish progress to.
	 * @throws IOException
	 *             an error occurred during connectivity checking.
	 */
	private void checkCommitTree(ConnectivityCheckInfo connectivityCheckInfo,
			ObjectWalk ow, Set<ObjectId> parents, ProgressMonitor pm)
			throws IOException {
		RevCommit c;
		ObjectIdSubclassMap<ObjectId> newObjectIds = connectivityCheckInfo
				.getParser()
				.getNewObjectIds();
		while ((c = ow.next()) != null) {
			pm.update(1);
			if (connectivityCheckInfo.isCheckObjects()
					&& !c.has(RevFlag.UNINTERESTING)
					&& !newObjectIds.contains(c)) {
				throw new MissingObjectException(c, Constants.TYPE_COMMIT);
			}
			for (RevCommit p : c.getParents()) {
				if (p.has(RevFlag.UNINTERESTING)) {
					parents.add(p.copy());
				}
			}
		}
	}

	/**
	 * @param connectivityCheckInfo
	 *            Source for connectivity check.
	 * @param ow
	 *            Walk which can also check blobs.
	 * @param pm
	 *            Monitor to publish progress to.
	 * @return objects which were not sent and are not in the tree of a parent
	 *         either.
	 * @throws IOException
	 *             an error occurred during connectivity checking.
	 *
	 */
	private Set<RevObject> checkObjects(
			ConnectivityCheckInfo connectivityCheckInfo, ObjectWalk ow,
			ProgressMonitor pm) throws IOException {
		Set<RevObject> unknown = new LinkedHashSet<>();
		RevObject o;
		ObjectIdSubclassMap<ObjectId> newObjectIds = connectivityCheckInfo
				.getParser()
				.getNewObjectIds();

		while ((o = ow.nextObject()) != null) {
			pm.update(1);
			if (o.has(RevFlag.UNINTERESTING)) {
				continue;
			}

			if (connectivityCheckInfo.isCheckObjects()) {
				if (!newObjectIds.contains(o)) {
					unknown.add(o);
					if (o instanceof RevTree) {
						ow.skipTree();
					}
				}
				continue;
			}

			if (o instanceof RevBlob
					&& !connectivityCheckInfo.getRepository().getObjectDatabase()
							.has(o)) {
				throw new MissingObjectException(o, Constants.TYPE_BLOB);
			}
		}

		if (connectivityCheckInfo.isCheckObjects()) {
			for (ObjectId id : connectivityCheckInfo.getParser()
					.getBaseObjectIds()) {
				o = ow.parseAny(id);
				if (!o.has(RevFlag.UNINTERESTING)) {
					unknown.add(o);
				}
			}
		}
		return unknown;
	}

	/**
	 * Clients may omit any object, or use it as a delta base, if it is
	 * reachable from what they know the server to have. That is not necessarily
	 * the parent of a new commit or the current tip of a ref.
	 *
	 * @param connectivityCheckInfo
	 *            Source for connectivity check.
	 * @param reader
	 *            Reader to load objects and bitmaps from.
	 * @param unknown
	 *            Objects to search for, found ones are removed.
	 * @param parents
	 *            Parents of new commits which are reachable from haves.
	 * @param haves
	 *            Set of references known for client.
	 * @param pm
	 *            Monitor to publish progress to.
	 * @throws IOException
	 *             an error occurred during connectivity checking, or an object
	 *             was not found.
	 */
	private static void checkHistory(
			ConnectivityCheckInfo connectivityCheckInfo, ObjectReader reader,
			Set<RevObject> unknown, Set<ObjectId> parents, Set<ObjectId> haves,
			ProgressMonitor pm) throws IOException {
		BitmapIndex bitmaps = reader.getBitmapIndex();
		try (LimitedWalk walk = new LimitedWalk(reader,
				bitmaps != null ? MAX_OBJECTS_BEYOND_BITMAPS
						: MAX_OBJECTS_WITHOUT_BITMAPS)) {
			if (bitmaps != null) {
				BitmapWalker bitmapWalker = new BitmapWalker(walk, bitmaps, pm);
				BitmapBuilder seen = bitmapWalker.findObjects(parents, null,
						true);
				unknown.removeIf(seen::contains);
				if (!unknown.isEmpty()) {
					unknown.removeIf(bitmapWalker.findObjects(haves, seen,
							true)::contains);
				}
			} else {
				for (ObjectId have : haves) {
					walk.markStart(walk.parseAny(have));
				}
				removeReachable(walk, unknown, pm);
			}
			// If the history is too long, delta bases in the current tree of a
			// ref must still be accepted.
			if (!unknown.isEmpty() && walk.remaining <= 0
					&& !connectivityCheckInfo.getParser().getBaseObjectIds()
							.isEmpty()) {
				removeReachableFromTrees(reader, unknown, haves, pm);
			}
		}
		if (!unknown.isEmpty()) {
			RevObject o = unknown.iterator().next();
			throw new MissingObjectException(o, o.getType());
		}
	}

	private static void removeReachableFromTrees(ObjectReader reader,
			Set<RevObject> unknown, Set<ObjectId> haves, ProgressMonitor pm)
			throws IOException {
		try (ObjectWalk walk = new ObjectWalk(reader)) {
			for (ObjectId have : haves) {
				RevObject o = walk.peel(walk.parseAny(have));
				walk.markStart(
						o instanceof RevCommit ? ((RevCommit) o).getTree() : o);
			}
			removeReachable(walk, unknown, pm);
		}
	}

	private static void removeReachable(ObjectWalk walk, Set<RevObject> unknown,
			ProgressMonitor pm) throws IOException {
		RevObject o;
		while ((o = walk.next()) != null) {
			unknown.remove(o);
			pm.update(1);
		}
		while (!unknown.isEmpty() && (o = walk.nextObject()) != null) {
			unknown.remove(o);
			pm.update(1);
		}
	}

	/** Stops early instead of visiting too many objects. */
	private static class LimitedWalk extends ObjectWalk {
		private int remaining;

		LimitedWalk(ObjectReader reader, int limit) {
			super(reader);
			remaining = limit;
		}

		@Override
		public RevCommit next() throws IOException {
			return --remaining > 0 ? super.next() : null;
		}

		@Override
		public RevObject nextObject() throws IOException {
			return --remaining > 0 ? super.nextObject() : null;
		}
	}
}
