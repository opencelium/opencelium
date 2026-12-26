package io.opencelium.execution.authentication;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The stop of 1 run, as the requests of its nodes see it. All nodes of the run share 1 object. The reason of the stop is
 * not in it, because each reason has the same effect on a request.
 * <p>
 * Each part of the engine that sends a request looks at the stop before the send. {@link AuthenticationRun} looks before it
 * builds the request, so a request that it builds at the stop still goes out. A request that is open at the stop comes to
 * its end, because nobody knows if the external system already did its work: the stop never interrupts a thread with an open
 * request. It interrupts only a calculation, which has no effect in an external system and can need much time or wait for
 * memory: {@link #resultBeforeTheStop} is the 1 place where the interrupt can come.
 */
public final class RunStop {

	/** Each thread that calculates now. Guarded by this object. */
	private final Set<Thread> calculating = new HashSet<>();

	private final BooleanSupplier over;

	/** Guarded by this object. */
	private boolean set;

	/** Makes a stop that only {@link #set()} sets. */
	public RunStop() {
		this(() -> false);
	}

	/**
	 * Makes a stop that also sets itself, at the first look after the end of the run time.
	 *
	 * @param over gives {@code true} when the time of the run is over. Each look at a stop that is not set asks it, and holds
	 *             the lock of this object during the call. So it must not wait for a lock.
	 */
	public RunStop(BooleanSupplier over) {
		this.over = over;
	}

	/**
	 * Stops the run: no new request of its nodes goes out, and each open calculation ends. Nothing takes the stop back. The
	 * call throws nothing, also when the JVM has no memory, which can be the reason of the stop.
	 */
	public synchronized void set() {
		if (set) {
			return;
		}
		set = true;
		try {
			calculating.forEach(Thread::interrupt);
		}
		catch (RuntimeException | Error noMemory) {
			// A calculation without its interrupt comes to its own end, and its node then sees the stop.
		}
	}

	/** @return {@code true} when no new request of the run must go out */
	public synchronized boolean isSet() {
		if (!set && over.getAsBoolean()) {
			set();
		}
		return set;
	}

	/**
	 * Does work that only calculates, and ends it at the stop with an interrupt of the current thread. The interrupt comes
	 * only during this call, and the thread has no interrupt flag of the stop after it. So the interrupt never reaches the
	 * work after this call, for example a request or a report.
	 *
	 * @param work calculates values of the run. It sends nothing and does not call this operation. At an interrupt, it
	 *             throws a {@link CancellationException} or goes on to its end.
	 * @param <T>  what the work gives, never {@code null}
	 * @return the result of the work; empty when the stop came before the work or ended it. Work that came to its end has
	 *         its result, also when the stop came during it.
	 * @throws CancellationException when something else than the stop ended the work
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

	/** @return {@code false} when the stop is set already, and the work must not start */
	private synchronized boolean start() {
		boolean permitted = !isSet();
		if (permitted) {
			calculating.add(Thread.currentThread());
		}
		return permitted;
	}

	/** After this step, no interrupt of the stop can come any more. One that came before it is still on the thread. */
	private synchronized void end() {
		calculating.remove(Thread.currentThread());
		if (set) {
			Thread.interrupted();
		}
	}

}
