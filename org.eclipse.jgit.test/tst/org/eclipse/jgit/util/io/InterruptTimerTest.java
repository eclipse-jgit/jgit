/*
 * Copyright (C) 2025, NVIDIA CORPORATION
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.util.io;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

public class InterruptTimerTest {
	private static final int MULTIPLIER = 10; // Increase if tests get flaky
	private static final int BUFFER = 100; // Increase if tests get flaky
	private static final int REPEATS = 20; // Increase to stress test more

	private static final int SHORT_ENOUGH = 10;
	private static final int TOO_LONG = SHORT_ENOUGH * MULTIPLIER + BUFFER;
	private static final int TIMEOUT_LONG_ENOUGH = TOO_LONG;
	private static final int TIMEOUT_TOO_SHORT = SHORT_ENOUGH;

	private InterruptTimer timer;

	@Before
	public void setUp() {
		timer = new InterruptTimer();
	}

	@After
	public void tearDown() {
		timer.terminate();
		for (Thread t : active())
			assertFalse(t instanceof InterruptTimer.TimerThread);
	}

	@Test
	public void testShortEnough() {
		int interrupted = 0;
		try {
			timer.begin(TIMEOUT_LONG_ENOUGH);
			Thread.sleep(SHORT_ENOUGH);
			timer.end();
		} catch (InterruptedException e) {
			interrupted++;
			Thread.currentThread().interrupt();
		}
		assertEquals("Was Not Interrupted", interrupted, 0);
	}

	@Test
	public void testTooLong() {
		int interrupted = 0;
		try {
			timer.begin(TIMEOUT_TOO_SHORT);
			Thread.sleep(TOO_LONG);
			timer.end();
		} catch (InterruptedException e) {
			interrupted++;
			Thread.currentThread().interrupt();
		}
		assertEquals("Was Interrupted", interrupted, 1);
	}

	@Test
	public void testNotInterruptedAfterEnd() {
		int interrupted = 0;
		try {
			timer.begin(TIMEOUT_LONG_ENOUGH);
			Thread.sleep(SHORT_ENOUGH);
			timer.end();
			Thread.sleep(TIMEOUT_LONG_ENOUGH * 3);
		} catch (InterruptedException e) {
			interrupted++;
			Thread.currentThread().interrupt();
		}
		assertEquals("Was Not Interrupted Even After End", interrupted, 0);
	}

	@Test
	public void testNotInterruptedAfterEndRacingTheTimeout() throws Exception {
		for (int i = 0; i < REPEATS * 5; i++) {
			timer.begin(TIMEOUT_TOO_SHORT);
			long expires = System.nanoTime() + TIMEOUT_TOO_SHORT * 1_000_000L;
			while (System.nanoTime() < expires)
				Thread.onSpinWait();
			timer.end();
			assertFalse("Interrupted After End",
					Thread.currentThread().isInterrupted());
			Thread.sleep(TIMEOUT_TOO_SHORT * 2);
		}
	}

	@Test
	public void testRestartBeforeTimeout() {
		int interrupted = 0;
		try {
			timer.begin(TIMEOUT_LONG_ENOUGH * 2);
			Thread.sleep(SHORT_ENOUGH);
			timer.end();
			timer.begin(TIMEOUT_LONG_ENOUGH);
			Thread.sleep(SHORT_ENOUGH);
			timer.end();
		} catch (InterruptedException e) {
			interrupted++;
			Thread.currentThread().interrupt();
		}
		assertEquals("Was Not Interrupted Even When Restarted Before Timeout", interrupted, 0);
	}

	@Test
	public void testSecondExpiresBeforeFirst() {
		int interrupted = 0;
		try {
			timer.begin(TIMEOUT_LONG_ENOUGH * 3);
			Thread.sleep(SHORT_ENOUGH);
			timer.end();
			timer.begin(TIMEOUT_TOO_SHORT);
			Thread.sleep(TOO_LONG);
			timer.end();
		} catch (InterruptedException e) {
			interrupted++;
			Thread.currentThread().interrupt();
		}
		assertEquals("Was Interrupted Even When Second Timeout Expired Before First", interrupted, 1);
	}

	@Test
	public void testRepeatedShortEnough() {
		int interrupted = 0;
		for (int i = 0; i < REPEATS; i++) {
			try {
				timer.begin(TIMEOUT_LONG_ENOUGH);
				Thread.sleep(SHORT_ENOUGH);
				timer.end();
			} catch (InterruptedException e) {
				interrupted++;
				Thread.currentThread().interrupt();
			}
		}
		assertEquals("Was Never Interrupted", interrupted, 0);
	}

	@Test
	public void testRepeatedTooLong() {
		int interrupted = 0;
		for (int i = 0; i < REPEATS; i++) {
			try {
				timer.begin(TIMEOUT_TOO_SHORT);
				Thread.sleep(TOO_LONG);
				timer.end();
			} catch (InterruptedException e) {
				interrupted++;
				Thread.currentThread().interrupt();
			}
		}
		assertEquals("Was always Interrupted", interrupted, REPEATS);
	}

	@Test
	public void testRepeatedShortThanTooLong() {
		int interrupted = 0;
		for (int i = 0; i < REPEATS; i++) {
			try {
				timer.begin(TIMEOUT_LONG_ENOUGH);
				Thread.sleep(SHORT_ENOUGH);
				timer.end();
			} catch (InterruptedException e) {
				interrupted++;
				Thread.currentThread().interrupt();
			}
		}
		assertEquals("Was Not Interrupted Early", interrupted, 0);
		try {
			timer.begin(TIMEOUT_TOO_SHORT);
			Thread.sleep(TOO_LONG);
			timer.end();
		} catch (InterruptedException e) {
			interrupted++;
			Thread.currentThread().interrupt();
		}
		assertEquals("Was Interrupted On Long", interrupted, 1);
	}

	@Test
	public void testManyTimersOnManyThreads() throws Exception {
		int threads = 20;
		AtomicInteger wrong = new AtomicInteger();
		Thread[] workers = new Thread[threads];
		for (int i = 0; i < threads; i++) {
			boolean tooSlow = i % 2 == 0;
			workers[i] = new Thread(() -> {
				InterruptTimer t = new InterruptTimer();
				boolean interrupted = false;
				try {
					t.begin(tooSlow ? TIMEOUT_TOO_SHORT : TIMEOUT_LONG_ENOUGH);
					Thread.sleep(tooSlow ? TOO_LONG : SHORT_ENOUGH);
					t.end();
				} catch (InterruptedException e) {
					interrupted = true;
				} finally {
					Thread.interrupted();
					t.terminate();
				}
				if (interrupted != tooSlow)
					wrong.incrementAndGet();
			});
			workers[i].start();
		}
		for (Thread w : workers)
			w.join();
		assertEquals("Timers Interrupted Wrongly", 0, wrong.get());
	}

	@Test
	public void testNotInterruptedAfterEndFollowingFireAndTerminate() {
		InterruptTimer other = new InterruptTimer();
		other.begin(TIMEOUT_TOO_SHORT);
		long expires = System.nanoTime() + TOO_LONG * 1_000_000L;
		while (!Thread.currentThread().isInterrupted()
				&& System.nanoTime() < expires)
			Thread.onSpinWait();
		assertTrue("Timer Fired", Thread.currentThread().isInterrupted());
		Thread terminator = new Thread(other::terminate);
		terminator.start();
		while (terminator.isAlive())
			Thread.onSpinWait();
		other.end();
		assertFalse("Interrupted After End",
				Thread.currentThread().isInterrupted());
	}

	@Test
	public void testEndKeepsInterruptNotCausedByTimer() {
		timer.begin(TIMEOUT_LONG_ENOUGH);
		Thread.currentThread().interrupt();
		timer.end();
		assertTrue("Interrupt Cleared After Begin", Thread.interrupted());

		Thread.currentThread().interrupt();
		timer.end();
		assertTrue("Interrupt Cleared Without Begin", Thread.interrupted());
	}

	@Test
	public void testInterruptingTimerThreadDoesNotSpin() throws Exception {
		Thread timerThread = null;
		for (Thread t : active())
			if (t instanceof InterruptTimer.TimerThread)
				timerThread = t;
		ThreadMXBean threads = ManagementFactory.getThreadMXBean();
		Assume.assumeNotNull(timerThread);
		Assume.assumeTrue(threads.isThreadCpuTimeSupported());
		timerThread.interrupt();
		Thread.sleep(TOO_LONG);
		long before = threads.getThreadCpuTime(timerThread.getId());
		Thread.sleep(TOO_LONG * 2);
		long spentMillis = (threads.getThreadCpuTime(timerThread.getId())
				- before) / 1_000_000;
		assertTrue("Timer Thread Spins", spentMillis < TOO_LONG);

		int interrupted = 0;
		try {
			timer.begin(TIMEOUT_TOO_SHORT);
			Thread.sleep(TOO_LONG);
			timer.end();
		} catch (InterruptedException e) {
			interrupted++;
			Thread.currentThread().interrupt();
		}
		assertEquals("Was Interrupted", interrupted, 1);
	}

	@Test
	public void testTimerThreadEndsWhenTimersAreGarbageCollected()
			throws Exception {
		timer.terminate();
		createAbandonedTimers();
		long giveUp = System.currentTimeMillis() + 30_000;
		while (timerThreadExists() && System.currentTimeMillis() < giveUp) {
			System.gc();
			Thread.sleep(100);
		}
		assertFalse("Timer Thread Still Running", timerThreadExists());
	}

	private static void createAbandonedTimers() {
		for (int i = 0; i < 3; i++) {
			InterruptTimer abandoned = new InterruptTimer();
			abandoned.begin(TIMEOUT_LONG_ENOUGH);
			abandoned.end();
		}
	}

	private static boolean timerThreadExists() {
		for (Thread t : active())
			if (t instanceof InterruptTimer.TimerThread)
				return true;
		return false;
	}

	private static List<Thread> active() {
		Thread[] all = new Thread[16];
		int n = Thread.currentThread().getThreadGroup().enumerate(all);
		while (n == all.length) {
			all = new Thread[all.length * 2];
			n = Thread.currentThread().getThreadGroup().enumerate(all);
		}
		return Arrays.asList(all).subList(0, n);
	}
}
