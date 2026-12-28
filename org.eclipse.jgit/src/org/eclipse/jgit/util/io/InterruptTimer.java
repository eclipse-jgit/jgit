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
import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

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
 * One background thread, shared by all timers, sleeps until the earliest
 * deadline and interrupts the thread which called {@link #begin(int)}. It is
 * up to the caller to ensure that the operations within the work block between
 * the matched begin and end calls tests the interrupt flag (most IO operations
 * do).
 * <p>
 * The background thread is started when the first timer is created and exits
 * once the last one is terminated. Best to call {@link #terminate()} when a
 * timer is no longer needed, however a timer which is garbage collected without
 * being terminated is forgotten by the background thread, but only some time
 * after it was collected.
 *
 * @see TimeoutInputStream
 */
public final class InterruptTimer {
	/** The deadline of a timer which is not armed. */
	private static final long UNARMED = 0;

	/**
	 * Time in ms when the timer fires, or UNARMED. Guarded by
	 * synchronizing on {@link TimerThread}.
	 */
	long deadline;

	private Thread callingThread;

	private volatile boolean terminated;

	/**
	 * Create a new timer.
	 */
	public InterruptTimer() {
		TimerThread.register(this);
	}

	/**
	 * Create a new timer to signal on interrupt on the caller.
	 * <p>
	 * The timer thread is shared by all timers, and is created in the
	 * ThreadGroup of the thread that creates a timer when none is running.
	 *
	 * @param threadName
	 *            ignored, the shared timer thread has a fixed name.
	 * @deprecated the timer thread is shared and has a fixed name, use
	 *             {@link #InterruptTimer()} instead
	 */
	@Deprecated
	public InterruptTimer(String threadName) {
		TimerThread.register(this);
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
		if (terminated)
			throw new IllegalStateException(JGitText.get().timerAlreadyTerminated);
		Thread.interrupted();
		TimerThread.begin(this, timeoutMillis);
	}

	/**
	 * Disable the interrupt timer, as the operation is complete.
	 */
	public void end() {
		TimerThread.end(this);
	}

	/**
	 * Disable this timer for good. If no other timer exists, shutdown the timer
	 * thread and wait for it to terminate.
	 */
	public void terminate() {
		terminated = true;
		TimerThread.terminate(this)
				.ifPresent(InterruptTimer::joinUninterruptibly);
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

	/**
	 * Timer thread, able to serve any number of {@link InterruptTimer}s.
	 * <p>
	 * Every timer is kept in a set from the time it is created until it is
	 * terminated, and arming or ending a timer only changes its own deadline.
	 * The thread sleeps until the earliest deadline of the armed timers,
	 * interrupting the calling thread of every timer whose deadline has passed.
	 * One thread at a time is current, and all state is accessed only while
	 * synchronized on this class.
	 */
	static final class TimerThread extends Thread {
		/** Longest the timer thread sleeps between checks while idle. */
		private static final long IDLE_SLEEP_MILLIS = 1000;

		/** The thread serving the timers, replaced when it starts shutting down. */
		private static TimerThread current;

		/**
		 * All timers not yet terminated. Held weakly, so that one which was
		 * garbage collected without being terminated is forgotten. Accessed
		 * only while synchronized on this class.
		 */
		private final Set<InterruptTimer> timers = Collections
				.newSetFromMap(new WeakHashMap<>());

		/** Time run() will next wake without being notified. */
		private long nextWakeUpTimeMillis;

		/** Once set, this TimerThread should no longer be used. */
		private boolean terminated;

		private TimerThread() {
			setName("JGit-InterruptTimer"); //$NON-NLS-1$
			setDaemon(true);
		}

		@Override
		public void run() {
			synchronized (TimerThread.class) {
				while (current == this && !terminated) {
					try {
						if (timers.isEmpty()) {
							terminated = true;
							return;
						}
						long now = now();
						nextWakeUpTimeMillis = getNextWakeUpTimeMillis(now);
						TimerThread.class.wait(nextWakeUpTimeMillis - now);
					} catch (InterruptedException e) {
						// Treat an interrupt as notice to examine state.
					}
				}
			}
		}

		/**
		 * Get the time run() should next wake without being notified, after
		 * interrupting the callers of the timers which are due.
		 *
		 * @param now
		 *            the current time in ms
		 * @return the earliest deadline of the armed timers, else a time to
		 *         check again
		 */
		private long getNextWakeUpTimeMillis(long now) {
			long next = UNARMED;
			for (InterruptTimer timer : timers) {
				long deadline = getDeadlineOrInterruptIfNeeded(timer, now);
				if (!isArmed(next) || (isArmed(deadline) && deadline < next)) {
					next = deadline;
				}
			}
			// Avoid expensive notifications in begin/end loops by
			// keeping a deadline while idle
			return isArmed(next) ? next : now + IDLE_SLEEP_MILLIS;
		}

		/**
		 * Get the deadline of a timer, or interrupt its calling thread if the
		 * timer is due.
		 *
		 * @param timer
		 *            the timer to check
		 * @param now
		 *            the current time in ms
		 * @return the deadline of the timer, or 0 if it is not armed or it was
		 *         due and has been interrupted
		 */
		private long getDeadlineOrInterruptIfNeeded(InterruptTimer timer,
				long now) {
			if (timer.deadline == UNARMED || timer.deadline > now) {
				return timer.deadline;
			}
			timer.deadline = UNARMED;
			timer.callingThread.interrupt();
			return UNARMED;
		}

		public static synchronized void register(InterruptTimer timer) {
			if (current == null || current.terminated) {
				TimerThread thread = new TimerThread();
				thread.start(); // if this fails, don't leave current unstarted
				current = thread;
			}
			current.timers.add(timer);
		}

		public static synchronized void begin(
				InterruptTimer timer, int timeoutMillis) {
			timer.callingThread = Thread.currentThread();
			timer.deadline = now() + timeoutMillis;
			if (timer.deadline < current.nextWakeUpTimeMillis) {
				TimerThread.class.notifyAll();
			} // else avoid the expensive notify when the runloop will already wake in time
		}

		public static synchronized void end(InterruptTimer timer) {
			if (timer.deadline == UNARMED) {
				// Already fired (or not armed): clear any interrupt delivered.
				Thread.interrupted();
			} else {
				timer.deadline = UNARMED;
			}
		}

		/**
		 * Forget a timer, and stop the timer thread if no other timer exists.
		 *
		 * @return the thread to wait for, or empty if other timers exist.
		 */
		public static synchronized Optional<TimerThread> terminate(
				InterruptTimer timer) {
			timer.deadline = UNARMED;
			if (current != null) {
				current.timers.remove(timer);
				if (current.timers.isEmpty()) {
					current.terminated = true;
					TimerThread.class.notifyAll();
					return Optional.of(current);
				}
			}
			return Optional.empty();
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
