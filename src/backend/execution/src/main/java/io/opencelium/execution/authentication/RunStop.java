package io.opencelium.execution.authentication;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The stop must never interrupt a thread with an open request, because nobody knows if the external system already did
 * its work.
 */
public final class RunStop {

	private final Set<Thread> calculating = new HashSet<>();

	private final BooleanSupplier over;

	private boolean set;

	private boolean preventedAScript;

	private boolean preventedATry;

	private boolean preventedARequest;

	private volatile boolean leavesItsNodesOpen;

	public RunStop() {
		this(() -> false);
	}

	/** A look at the stop calls {@code over} with the lock of this object, so it must not wait for a lock. */
	public RunStop(BooleanSupplier over) {
		this.over = over;
	}

	/** The process ends, and the next one continues the run: a node that this stop ends has no result then. */
	public void leaveItsNodesOpen() {
		leavesItsNodesOpen = true;
	}

	/** Another reason stops the run, so its nodes end in this process. */
	public void endTheRun() {
		leavesItsNodesOpen = false;
	}

	public boolean leavesItsNodesOpen() {
		return leavesItsNodesOpen;
	}

	public synchronized void set() {
		if (set) {
			return;
		}
		set = true;
		try {
			calculating.forEach(Thread::interrupt);
		}
		catch (RuntimeException | Error noMemory) {
			// No exception, because a full memory can be the reason of the stop. A calculation or a wait without its
			// interrupt comes to its own end, and its node then sees the stop.
		}
	}

	public synchronized boolean isSet() {
		if (!set && over.getAsBoolean()) {
			set();
		}
		return set;
	}

	/**
	 * Only for a script that would start now: the answer {@code true} counts as a prevented script, which can change
	 * the end state of the run.
	 */
	public synchronized boolean preventsTheNextScript() {
		boolean prevented = isSet();
		preventedAScript = preventedAScript || prevented;
		return prevented;
	}

	public synchronized boolean preventedAScript() {
		return preventedAScript;
	}

	/** Like {@link #preventsTheNextScript}, for the next try of a failed request. */
	public synchronized boolean preventsTheNextTry() {
		boolean prevented = isSet();
		preventedATry = preventedATry || prevented;
		return prevented;
	}

	public synchronized boolean preventedATry() {
		return preventedATry;
	}

	/** Like {@link #preventsTheNextScript}, for the next request of a divided list. */
	public synchronized boolean preventsTheNextRequest() {
		boolean prevented = isSet();
		preventedARequest = preventedARequest || prevented;
		return prevented;
	}

	public synchronized boolean preventedARequest() {
		return preventedARequest;
	}

	/**
	 * The work must send nothing, because the interrupt can come at each moment of it. It must run each script with
	 * {@link #withoutInterrupt}, must not call this operation again, and can end at the interrupt only with a
	 * {@link CancellationException}.
	 */
	public <T> Optional<T> resultBeforeTheStop(Supplier<T> work) {
		if (!start()) {
			return Optional.empty();
		}
		try {
			return Optional.of(work.get());
		}
		catch (CancellationException ended) {
			if (isSet()) {
				return Optional.empty();
			}
			throw ended;
		}
		finally {
			end();
		}
	}

	/**
	 * When the stop comes during the part, the interrupt comes directly after it, so that no later calculation of the
	 * work goes on.
	 */
	public <T> T withoutInterrupt(Supplier<T> part) {
		boolean calculates = pause();
		try {
			return part.get();
		}
		finally {
			if (calculates) {
				goOn();
			}
		}
	}

	private synchronized boolean pause() {
		boolean calculates = calculating.contains(Thread.currentThread());
		if (calculates) {
			end();
		}
		return calculates;
	}

	private synchronized void goOn() {
		calculating.add(Thread.currentThread());
		if (isSet()) {
			Thread.currentThread().interrupt();
		}
	}

	private synchronized boolean start() {
		boolean permitted = !isSet();
		if (permitted) {
			calculating.add(Thread.currentThread());
		}
		return permitted;
	}

	private synchronized void end() {
		calculating.remove(Thread.currentThread());
		// An interrupt that came before is still on the thread, and it must not reach the next request.
		if (set) {
			Thread.interrupted();
		}
	}

}
