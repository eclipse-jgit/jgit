/*
 * Copyright (C) 2009, Google Inc. and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.util.io;

import java.text.MessageFormat;

import org.eclipse.jgit.internal.JGitText;

/**
 * Triggers an interrupt on the calling thread if it doesn't complete a block.
 * <p>
 * Classes can use this to trip an alarm interrupting the calling thread if it
 * doesn't complete a block within the specified timeout. Typical calling
 * pattern is:
 *
 * <pre>
 * private InterruptTimer myTimer = ...;
 * void foo() {
 *   try {
 *     myTimer.begin(timeout);
 *     // work
 *   } finally {
 *     myTimer.end();
 *   }
 * }
 * </pre>
 * <p>
 * An InterruptTimer is not recursive. To implement recursive timers,
 * independent InterruptTimer instances are required. A single InterruptTimer
 * may be shared between objects which won't recursively call each other.
 * <p>
 * Each InterruptTimer spawns one background thread to sleep the specified time
 * and interrupt the thread which called {@link #begin(int)}. It is up to the
 * caller to ensure that the operations within the work block between the
 * matched begin and end calls tests the interrupt flag (most IO operations do).
 * <p>
 * To terminate the background thread, use {@link #terminate()}. If the
 * application fails to terminate the thread, it will (eventually) terminate
 * itself when the InterruptTimer instance is garbage collected.
 *
 * @see TimeoutInputStream
 */
public final class InterruptTimer {
	/** The deadline of a timer which is not armed. */
	private static final long UNARMED = 0;

	private final AlarmState state;

	private final AlarmThread thread;

	final AutoKiller autoKiller;

	/**
	 * Create a new timer with a default thread name.
	 */
	public InterruptTimer() {
		this("JGit-InterruptTimer"); //$NON-NLS-1$
	}

	/**
	 * Create a new timer to signal on interrupt on the caller.
	 * <p>
	 * The timer thread is created in the calling thread's ThreadGroup.
	 *
	 * @param threadName
	 *            name of the timer thread.
	 */
	public InterruptTimer(String threadName) {
		state = new AlarmState();
		autoKiller = new AutoKiller(state);
		thread = new AlarmThread(threadName, state);
		thread.start();
	}

	/**
	 * Arm the interrupt timer before entering a blocking operation.
	 *
	 * @param timeoutMillis
	 *            number of milliseconds before the interrupt should trigger.
	 *            Must be &gt; 0.
	 */
	public void begin(int timeoutMillis) {
		if (timeoutMillis <= 0)
			throw new IllegalArgumentException(MessageFormat.format(
					JGitText.get().invalidTimeout,
					Integer.valueOf(timeoutMillis)));
		Thread.interrupted();
		state.begin(timeoutMillis);
	}

	/**
	 * Disable the interrupt timer, as the operation is complete.
	 */
	public void end() {
		state.end();
	}

	/**
	 * Shutdown the timer thread, and wait for it to terminate.
	 */
	public void terminate() {
		state.terminate();
		joinUninterruptibly(thread);
	}

	/**
	 * Wait for a thread to end, however often the calling thread is
	 * interrupted meanwhile. If interrupted, the interrupt will be pending
	 * afterwards.
	 *
	 * @param thread
	 *            the thread to wait for
	 */
	private static void joinUninterruptibly(Thread thread) {
		boolean interrupted = false;
		try {
			while (true) {
				try {
					thread.join();
					return;
				} catch (InterruptedException e) {
					interrupted = true;
				}
			}
		} finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	static final class AlarmThread extends Thread {
		AlarmThread(String name, AlarmState q) {
			super(q);
			setName(name);
			setDaemon(true);
		}
	}

	// The trick here is, the AlarmThread does not have a reference to the
	// AutoKiller instance, only the InterruptTimer itself does. Thus when
	// the InterruptTimer is GC'd, the AutoKiller is also unreachable and
	// can be GC'd. When it gets finalized, it tells the AlarmThread to
	// terminate, triggering the thread to exit gracefully.
	//
	private static final class AutoKiller {
		private final AlarmState state;

		AutoKiller(AlarmState s) {
			state = s;
		}

		@Override
		protected void finalize() throws Throwable {
			state.terminate();
		}
	}

	static final class AlarmState implements Runnable {
		/** Longest the timer thread sleeps between checks while idle. */
		private static final long IDLE_SLEEP_MILLIS = 1000;

		private Thread callingThread;

		/** Time in ms when the timer fires, or UNARMED. */
		private long deadline;

		/** Time run() will next wake without being notified. */
		private long nextWakeUpTimeMillis;

		private boolean terminated;

		AlarmState() {
			callingThread = Thread.currentThread();
		}

		@Override
		public synchronized void run() {
			while (!terminated && callingThread.isAlive()) {
				try {
					long now = now();
					nextWakeUpTimeMillis = getNextWakeUpTimeMillis(now);
					wait(nextWakeUpTimeMillis - now);
				} catch (InterruptedException e) {
					// Treat an interrupt as notice to examine state.
				}
			}
		}

		/**
		 * Get the time run() should next wake without being notified.
		 *
		 * @param now
		 *            the current time in ms
		 * @return the deadline if the timer is armed, else a time to check
		 *         again
		 */
		private long getNextWakeUpTimeMillis(long now) {
			long deadline = getDeadlineOrInterruptIfNeeded(now);
			// Avoid expensive notifications in begin/end loops by
			// keeping a deadline while idle
			return isArmed(deadline) ? deadline : now + IDLE_SLEEP_MILLIS;
		}

		/**
		 * Get the deadline, or interrupt the calling thread if it is due.
		 *
		 * @param now
		 *            the current time in ms
		 * @return the deadline, or 0 if the timer is not armed or it was due
		 *         and has been interrupted
		 */
		private long getDeadlineOrInterruptIfNeeded(long now) {
			if (deadline == UNARMED || deadline > now) {
				return deadline;
			}
			deadline = UNARMED;
			callingThread.interrupt();
			return UNARMED;
		}

		synchronized void begin(int timeoutMillis) {
			if (terminated)
				throw new IllegalStateException(JGitText.get().timerAlreadyTerminated);
			callingThread = Thread.currentThread();
			deadline = now() + timeoutMillis;
			if (deadline < nextWakeUpTimeMillis) {
				notifyAll();
			} // else avoid the expensive notify when the runloop will already wake in time
		}

		synchronized void end() {
			if (deadline == UNARMED) {
				// Already fired (or not armed): clear any interrupt delivered.
				Thread.interrupted();
			} else {
				deadline = UNARMED;
			}
		}

		synchronized void terminate() {
			if (!terminated) {
				deadline = UNARMED;
				terminated = true;
				notifyAll();
			}
		}

		/**
		 * Whether a deadline is a time at which the timer will fire, and not
		 * UNARMED.
		 */
		private static boolean isArmed(long deadline) {
			return deadline > 0;
		}

		private static long now() {
			return System.currentTimeMillis();
		}
	}
}
