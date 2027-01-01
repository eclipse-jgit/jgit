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
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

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

	/** The deadline of a timer which the timer thread has fired. */
	private static final long INTERRUPTING = -1;

	/**
	 * Time in ms when the timer should fire, UNARMED when it is not armed, or
	 * INTERRUPTING once the timer thread fired on it.
	 */
	final AtomicLong deadline = new AtomicLong();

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
	 * The thread sleeps until the earliest deadline of the armed timers, then
	 * interrupts the calling thread of each timer that is due. Arming and
	 * ending a timer only change its own deadline, so they rarely need a
	 * lock. The monitor of this class is held for a scan, and for changes to
	 * the set of timers or to the current thread.
	 */
	static final class TimerThread extends Thread {
		/** Longest the timer thread sleeps between checks while idle. */
		private static final long IDLE_SLEEP_MILLIS = 1000;

		/**
		 * The thread serving the timers. It can be replaced once it starts
		 * shutting down. Guarded by synchronizing on this class.
		 */
		private static volatile TimerThread current;

		/**
		 * All timers not yet terminated. Held weakly, so that one which was
		 * garbage collected without being terminated is forgotten. Accessed
		 * only while synchronized on this class.
		 */
		private final Set<InterruptTimer> timers = Collections
				.newSetFromMap(new WeakHashMap<>());

		/** Time run() will next wake without being notified. */
		private volatile long nextWakeUpTimeMillis;

		/** Once set, this TimerThread should no longer be used. */
		private boolean terminated;

		private TimerThread() {
			setName("JGit-InterruptTimer"); //$NON-NLS-1$
			setDaemon(true);
		}

		@Override
		public void run() {
			while (true) {
				long next;
				synchronized (TimerThread.class) {
					if (current != this || terminated) {
						return;
					}
					if (timers.isEmpty()) {
						terminated = true;
						return;
					}
					next = getNextWakeUpTimeMillis(now());
				}
				if (nextWakeUpTimeMillis != next) {
					nextWakeUpTimeMillis = next;
					continue;
				}
				// Sleep until the earliest deadline. A wake up before this
				// call is not lost, as unpark leaves a permit.
				long sleepMillis = nextWakeUpTimeMillis - now();
				LockSupport.parkNanos(this, sleepMillis * 1_000_000L);
			}
		}

		/**
		 * Interrupt the callers of the timers which are due. The monitor of
		 * this class must be held.
		 *
		 * @param now
		 *            the current time in ms
		 * @return the time to wake up next, as {@link #nextWakeUpTimeMillis}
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
			long deadline = timer.deadline.get();
			if (deadline == UNARMED || deadline == INTERRUPTING) {
				return UNARMED;
			}
			if (deadline > now) {
				return deadline;
			}
			// Interrupt thread unless already in end()
			if (timer.deadline.compareAndSet(deadline, INTERRUPTING)) {
				timer.callingThread.interrupt();
			}
			return UNARMED;
		}

		public static void register(InterruptTimer timer) {
			synchronized (TimerThread.class) {
				if (current == null || current.terminated) {
					TimerThread thread = new TimerThread();
					thread.start(); // if this fails, don't leave current unstarted
					current = thread;
				}
				current.timers.add(timer);
			}
		}

		public static void begin(InterruptTimer timer, int timeoutMillis) {
			timer.callingThread = Thread.currentThread();
			long deadline = now() + timeoutMillis;
			timer.deadline.set(deadline);
			TimerThread timerThread = current;
			if (deadline < timerThread.nextWakeUpTimeMillis) {
				LockSupport.unpark(timerThread);
			}
		}

		public static void end(InterruptTimer timer) {
			long deadline = timer.deadline.get();
			if (deadline == UNARMED || deadline == INTERRUPTING
					|| !timer.deadline.compareAndSet(deadline, UNARMED)) {
				// Since timeout interrupts get delivered while synchronized on
				// this class, synchronizing on it waits for any in-flight
				// delivery, so it can be cleared and no timeout reaches
				// callers after entering end().
				synchronized (TimerThread.class) {
					// Wait for a scan in progress.
				}
				timer.deadline.set(UNARMED);
				Thread.interrupted();
			}
		}

		/**
		 * Forget a timer, and stop the timer thread if no other timer exists.
		 *
		 * @return the thread to wait for, or empty if other timers exist.
		 */
		public static synchronized Optional<TimerThread> terminate(
				InterruptTimer timer) {
			timer.deadline.set(UNARMED);
			if (current != null) {
				current.timers.remove(timer);
				if (current.timers.isEmpty()) {
					current.terminated = true;
					LockSupport.unpark(current);
					return Optional.of(current);
				}
			}
			return Optional.empty();
		}

		/**
		 * Whether a deadline is a time at which the timer will fire, and neither
		 * UNARMED nor INTERRUPTING.
		 */
		private static boolean isArmed(long deadline) {
			return deadline > 0;
		}

		private static long now() {
			return System.currentTimeMillis();
		}
	}
}
