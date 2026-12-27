package io.opencelium.execution.authentication;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The stop of 1 run, as the requests and the scripts of its nodes see it. All nodes of the run share 1 object. The reason of
 * the stop is not in it, because each reason has the same effect on a request and on a script.
 * <p>
 * Each part of the engine that sends a request looks at the stop before the send. {@link AuthenticationRun} looks before it
 * builds the request, so a request that it builds at the stop still goes out. A request that is open at the stop comes to
 * its end, because nobody knows if the external system already did its work: the stop never interrupts a thread with an open
 * request. It interrupts only a calculation, which has no effect in an external system and can need much time or wait for
 * memory: {@link #resultBeforeTheStop} is the 1 place where the interrupt can come.
 * <p>
 * A script can be a part of such a calculation, but it follows the rule of a request. No script starts after the stop, and a
 * script that is open at the stop comes to its end: {@link #withoutInterrupt} keeps the interrupt away from it.
 */
public final class RunStop {

	/** Each thread that calculates now. Guarded by this object. */
	private final Set<Thread> calculating = new HashSet<>();

	private final BooleanSupplier over;

	/** Guarded by this object. */
	private boolean set;

	/** Guarded by this object. */
	private boolean preventedAScript;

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
	 * Stops the run: no new request of its nodes goes out, no new script starts, and each open calculation ends. Nothing
	 * takes the stop back. The call throws nothing, also when the JVM has no memory, which can be the reason of the stop.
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
	 * Asks for the start of a script. The script runner asks when the script would start, after its wait. A script that must
	 * not start is work that the stop prevents. Each thread can ask.
	 *
	 * @return {@code true} when no script of the run must start any more
	 */
	public synchronized boolean preventsTheNextScript() {
		boolean prevented = isSet();
		preventedAScript = preventedAScript || prevented;
		return prevented;
	}

	/** @return {@code true} when a script did not start because of the stop */
	public synchronized boolean preventedAScript() {
		return preventedAScript;
	}

	/**
	 * Does work that only calculates or runs scripts, and ends a calculation at the stop with an interrupt of the current
	 * thread. The interrupt comes only during this call, and the thread has no interrupt flag of the stop after it. So the
	 * interrupt never reaches the work after this call, for example a request or a report.
	 *
	 * @param work calculates values of the run, and runs each script with {@link #withoutInterrupt}. It sends nothing and does
	 *             not call this operation. At an interrupt, it throws a {@link CancellationException} or goes on to its end.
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

	/**
	 * Does a part of the work of {@link #resultBeforeTheStop} that the stop must not interrupt: a script with its wait for the
	 * script engine. The thread has no interrupt flag of the stop during this call. When the stop came before the end of the
	 * part, the interrupt comes directly after it, so that no later calculation of the work goes on. Outside
	 * {@link #resultBeforeTheStop}, no interrupt of the stop comes, and the call only does the part.
	 *
	 * @param part runs 1 script and waits for its end
	 * @param <T>  what the part gives
	 * @return the result of the part, also when the stop came during it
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

	/** @return {@code false} when the thread does no work that the stop can interrupt */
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
