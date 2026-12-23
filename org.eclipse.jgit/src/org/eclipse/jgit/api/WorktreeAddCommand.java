/*
 * Copyright (C) 2026, vogella GmbH and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.eclipse.jgit.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.eclipse.jgit.lib.Constants.HEAD;
import static org.eclipse.jgit.lib.Constants.R_HEADS;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.MessageFormat;

import org.eclipse.jgit.annotations.Nullable;
import org.eclipse.jgit.api.CreateBranchCommand.SetupUpstreamMode;
import org.eclipse.jgit.api.errors.BranchCheckedOutException;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.InvalidRefNameException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.RefAlreadyExistsException;
import org.eclipse.jgit.api.errors.RefNotFoundException;
import org.eclipse.jgit.api.errors.WorktreeException;
import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheCheckout;
import org.eclipse.jgit.internal.JGitText;
import org.eclipse.jgit.internal.storage.file.Worktrees;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.util.FileUtils;

/**
 * Adds a linked worktree to a repository, like {@code git worktree add}.
 * <p>
 * Without a branch the new worktree gets a detached HEAD at the start point.
 * With {@link #setBranch(String)} it checks out an existing branch, or a new
 * one with {@link #setCreateBranch(boolean)} or {@link #setOrphan(boolean)}. A
 * branch that another worktree has checked out is refused unless
 * {@link #setForce(boolean)} is set.
 *
 * @see <a href="https://git-scm.com/docs/git-worktree">Git documentation about
 *      worktree</a>
 * @since 8.1
 */
public class WorktreeAddCommand extends GitCommand<Worktree> {
	private static final String LOCKED = "locked"; //$NON-NLS-1$

	private File path;

	private String name;

	private String branch;

	private boolean createBranch;

	private boolean orphan;

	private String startPoint;

	private SetupUpstreamMode upstreamMode;

	private boolean force;

	private boolean checkout = true;

	private boolean lock;

	private String lockReason;

	private ProgressMonitor monitor = NullProgressMonitor.INSTANCE;

	/**
	 * Create a command adding a worktree to a repository.
	 *
	 * @param repo
	 *            the repository
	 */
	protected WorktreeAddCommand(Repository repo) {
		super(repo);
	}

	/**
	 * Set the working directory of the new worktree. It must not exist or be an
	 * empty directory.
	 *
	 * @param path
	 *            the working directory
	 * @return {@code this}
	 */
	public WorktreeAddCommand setPath(File path) {
		checkCallable();
		this.path = path;
		return this;
	}

	/**
	 * Set the name of the worktree's git directory below
	 * {@code $GIT_COMMON_DIR/worktrees}.
	 * <p>
	 * Defaults to the name of the working directory. A number is appended if
	 * the name is taken.
	 *
	 * @param name
	 *            the name
	 * @return {@code this}
	 */
	public WorktreeAddCommand setName(String name) {
		checkCallable();
		this.name = name;
		return this;
	}

	/**
	 * Set the branch to check out in the new worktree.
	 *
	 * @param branch
	 *            short name of a local branch, or {@code null} to detach HEAD
	 *            at the start point
	 * @return {@code this}
	 */
	public WorktreeAddCommand setBranch(@Nullable String branch) {
		checkCallable();
		this.branch = branch;
		return this;
	}

	/**
	 * Create the branch set with {@link #setBranch(String)} at the start point.
	 *
	 * @param createBranch
	 *            whether to create the branch
	 * @return {@code this}
	 */
	public WorktreeAddCommand setCreateBranch(boolean createBranch) {
		checkCallable();
		this.createBranch = createBranch;
		return this;
	}

	/**
	 * Check out the branch set with {@link #setBranch(String)} as a new unborn
	 * branch, leaving the worktree empty.
	 *
	 * @param orphan
	 *            whether to create an orphan branch
	 * @return {@code this}
	 */
	public WorktreeAddCommand setOrphan(boolean orphan) {
		checkCallable();
		this.orphan = orphan;
		return this;
	}

	/**
	 * Set the commit to check out, or to create the new branch at.
	 *
	 * @param startPoint
	 *            a revision string, {@code HEAD} if {@code null}
	 * @return {@code this}
	 */
	public WorktreeAddCommand setStartPoint(@Nullable String startPoint) {
		checkCallable();
		this.startPoint = startPoint;
		return this;
	}

	/**
	 * Set how a new branch tracks its start point.
	 *
	 * @param mode
	 *            the upstream mode, see {@link CreateBranchCommand}
	 * @return {@code this}
	 */
	public WorktreeAddCommand setUpstreamMode(SetupUpstreamMode mode) {
		checkCallable();
		this.upstreamMode = mode;
		return this;
	}

	/**
	 * Check out the branch even if another worktree has it checked out, and
	 * replace a registered worktree whose working directory is missing.
	 *
	 * @param force
	 *            whether to force
	 * @return {@code this}
	 */
	public WorktreeAddCommand setForce(boolean force) {
		checkCallable();
		this.force = force;
		return this;
	}

	/**
	 * Set whether to check out the files of HEAD. Without checkout the new
	 * worktree has HEAD set but no index and no files.
	 *
	 * @param checkout
	 *            whether to check out, {@code true} by default
	 * @return {@code this}
	 */
	public WorktreeAddCommand setCheckout(boolean checkout) {
		checkCallable();
		this.checkout = checkout;
		return this;
	}

	/**
	 * Lock the new worktree against pruning, moving and removal.
	 *
	 * @param lock
	 *            whether to lock
	 * @return {@code this}
	 */
	public WorktreeAddCommand setLock(boolean lock) {
		checkCallable();
		this.lock = lock;
		return this;
	}

	/**
	 * Set the reason stored with the lock.
	 *
	 * @param reason
	 *            the reason, or {@code null}
	 * @return {@code this}
	 */
	public WorktreeAddCommand setLockReason(@Nullable String reason) {
		checkCallable();
		this.lockReason = reason;
		return this;
	}

	/**
	 * Set the progress monitor used for the checkout.
	 *
	 * @param monitor
	 *            the monitor, or {@code null} for none
	 * @return {@code this}
	 */
	public WorktreeAddCommand setProgressMonitor(
			@Nullable ProgressMonitor monitor) {
		checkCallable();
		this.monitor = monitor != null ? monitor : NullProgressMonitor.INSTANCE;
		return this;
	}

	@Override
	public Worktree call() throws GitAPIException {
		checkCallable();
		setCallable(false);
		if (path == null) {
			throw new WorktreeException(JGitText.get().worktreePathRequired);
		}
		try {
			File workTree = path.getAbsoluteFile();
			checkWorkTree(workTree);
			String branchRef = resolveBranch();
			RevCommit commit = orphan ? null : resolveCommit(branchRef);
			return add(workTree, branchRef, commit);
		} catch (IOException e) {
			throw new JGitInternalException(e.getMessage(), e);
		}
	}

	private void checkWorkTree(File workTree)
			throws IOException, WorktreeException {
		if (workTree.exists()) {
			String[] children = workTree.list();
			if (children == null || children.length > 0) {
				throw new WorktreeException(MessageFormat.format(
						JGitText.get().worktreeDirectoryNotEmpty, workTree));
			}
		}
		File canonical = workTree.getCanonicalFile();
		for (Worktree wt : WorktreeListCommand.list(repo, null)) {
			File other = wt.getWorkTree();
			if (wt.isMain() || other == null
					|| !other.getCanonicalFile().equals(canonical)) {
				continue;
			}
			if (!force || wt.isLocked()) {
				throw new WorktreeException(MessageFormat.format(
						JGitText.get().worktreeAlreadyRegistered, workTree));
			}
			FileUtils.delete(wt.getGitDir(), FileUtils.RECURSIVE);
		}
	}

	@Nullable
	private String resolveBranch() throws GitAPIException, IOException {
		if (branch == null) {
			if (orphan) {
				throw new WorktreeException(
						JGitText.get().worktreeBranchNameRequired);
			}
			return null;
		}
		String fullName = R_HEADS + branch;
		if (!Repository.isValidRefName(fullName)) {
			throw new InvalidRefNameException(MessageFormat
					.format(JGitText.get().branchNameInvalid, branch));
		}
		Ref ref = repo.exactRef(fullName);
		if (createBranch || orphan) {
			if (ref != null) {
				throw new RefAlreadyExistsException(MessageFormat
						.format(JGitText.get().refAlreadyExists1, fullName));
			}
			return fullName;
		}
		if (ref == null) {
			throw new RefNotFoundException(MessageFormat
					.format(JGitText.get().refNotResolved, branch));
		}
		if (!force) {
			Worktree other = WorktreeListCommand.findWorktreeWithBranch(repo,
					fullName, false);
			if (other != null) {
				throw new BranchCheckedOutException(
						MessageFormat.format(
								JGitText.get().worktreeBranchCheckedOut,
								fullName, other.getWorkTree()),
						fullName, other.getWorkTree());
			}
		}
		return fullName;
	}

	private RevCommit resolveCommit(@Nullable String branchRef)
			throws GitAPIException, IOException {
		String revision = branchRef != null && !createBranch ? branchRef
				: startPoint != null ? startPoint : HEAD;
		ObjectId id = repo.resolve(revision + "^{commit}"); //$NON-NLS-1$
		if (id == null) {
			throw new RefNotFoundException(MessageFormat
					.format(JGitText.get().refNotResolved, revision));
		}
		try (RevWalk rw = new RevWalk(repo)) {
			return rw.parseCommit(id);
		}
	}

	private Worktree add(File workTree, @Nullable String branchRef,
			@Nullable RevCommit commit) throws GitAPIException, IOException {
		boolean createdWorkTree = !workTree.exists();
		File gitDir = allocateGitDir(workTree);
		boolean createdBranch = false;
		try {
			// Like C Git, lock the new worktree so that a concurrent prune
			// leaves it alone until it is complete.
			write(new File(gitDir, LOCKED), "initializing"); //$NON-NLS-1$
			FileUtils.mkdirs(workTree, true);
			File dotGit = new File(workTree, Constants.DOT_GIT);
			write(dotGit, "gitdir: " + gitDir.getAbsolutePath()); //$NON-NLS-1$
			write(new File(gitDir, Constants.GITDIR_FILE),
					dotGit.getCanonicalPath());
			write(new File(gitDir, Constants.COMMONDIR_FILE), "../.."); //$NON-NLS-1$
			write(new File(gitDir, HEAD), ObjectId.zeroId().name());

			if (createBranch) {
				CreateBranchCommand create = new CreateBranchCommand(repo)
						.setName(branch).setUpstreamMode(upstreamMode);
				if (startPoint != null) {
					create.setStartPoint(startPoint);
				} else {
					create.setStartPoint(commit);
				}
				create.call();
				createdBranch = true;
			}

			try (Repository worktreeRepo = new FileRepositoryBuilder()
					.setGitDir(gitDir).setWorkTree(workTree).build()) {
				updateHead(worktreeRepo, branchRef, commit);
				if (checkout && commit != null) {
					DirCache dc = worktreeRepo.lockDirCache();
					DirCacheCheckout co = new DirCacheCheckout(worktreeRepo, dc,
							commit.getTree());
					co.setProgressMonitor(monitor);
					co.checkout();
				}
			}

			if (lock) {
				write(new File(gitDir, LOCKED),
						lockReason != null ? lockReason : ""); //$NON-NLS-1$
			} else {
				FileUtils.delete(new File(gitDir, LOCKED));
			}
		} catch (IOException | GitAPIException | RuntimeException e) {
			rollback(gitDir, workTree, createdWorkTree,
					createdBranch ? branchRef : null);
			throw e;
		}
		for (Worktree wt : WorktreeListCommand.list(repo, null)) {
			if (gitDir.equals(wt.getGitDir())) {
				return wt;
			}
		}
		throw new IllegalStateException();
	}

	private File allocateGitDir(File workTree) throws IOException {
		File worktrees = new File(repo.getCommonDirectory(),
				Worktrees.WORKTREES);
		FileUtils.mkdirs(worktrees, true);
		String base = sanitize(name != null ? name : workTree.getName());
		for (int i = 0;; i++) {
			File dir = new File(worktrees, i == 0 ? base : base + i);
			// mkdir is atomic, so concurrent adds get different directories
			if (dir.mkdir()) {
				return dir;
			}
			if (!dir.exists()) {
				throw new IOException(MessageFormat
						.format(JGitText.get().cannotCreateDirectory, dir));
			}
		}
	}

	static String sanitize(String name) {
		StringBuilder sb = new StringBuilder(name.length());
		for (char c : name.toCharArray()) {
			boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
					|| (c >= '0' && c <= '9') || c == '-' || c == '_'
					|| c == '.';
			sb.append(ok ? c : '-');
		}
		while (sb.length() > 0 && sb.charAt(0) == '.') {
			sb.deleteCharAt(0);
		}
		while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '.') {
			sb.setLength(sb.length() - 1);
		}
		return sb.length() > 0 ? sb.toString() : "worktree"; //$NON-NLS-1$
	}

	private static void updateHead(Repository worktreeRepo,
			@Nullable String branchRef, @Nullable RevCommit commit)
			throws IOException {
		RefUpdate u = worktreeRepo.updateRef(HEAD, branchRef == null);
		RefUpdate.Result result;
		if (branchRef != null) {
			result = u.link(branchRef);
		} else {
			u.setNewObjectId(commit);
			u.setRefLogMessage("worktree add", false); //$NON-NLS-1$
			result = u.forceUpdate();
		}
		switch (result) {
		case NEW:
		case FORCED:
		case NO_CHANGE:
		case FAST_FORWARD:
			return;
		default:
			throw new IOException(MessageFormat.format(
					JGitText.get().updatingRefFailed, HEAD, branchRef, result));
		}
	}

	private void rollback(File gitDir, File workTree, boolean createdWorkTree,
			@Nullable String createdBranch) {
		try {
			FileUtils.delete(gitDir,
					FileUtils.RECURSIVE | FileUtils.SKIP_MISSING);
			FileUtils.delete(workTree,
					FileUtils.RECURSIVE | FileUtils.SKIP_MISSING);
			if (!createdWorkTree) {
				// it was an empty directory before
				FileUtils.mkdirs(workTree, true);
			}
			if (createdBranch != null) {
				RefUpdate u = repo.updateRef(createdBranch);
				u.setForceUpdate(true);
				u.delete();
			}
		} catch (IOException e) {
			// keep the original error
		}
	}

	private static void write(File file, String content) throws IOException {
		Files.writeString(file.toPath(), content + '\n', UTF_8);
	}
}
