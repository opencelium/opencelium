package io.opencelium.execution.authentication;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.execution.path.ResponsePath;

/**
 * The kept values of 1 connector in 1 run: the value of each step item with a lifetime, from the full response of its
 * authentication step to the end of that lifetime. All nodes of the run that have this connector share 1 object, also
 * when they execute at the same time. Another connector and another run have their own object, so they share no value.
 * <p>
 * The values can be credentials. They are only in the memory, and no text of the object shows them. A value whose
 * lifetime has ended stays in the memory until the next use of the object, so the caller drops the object at the end of
 * the run.
 */
public final class RunKeptValues {

	private final InstantSource clock;

	/** The thread that holds it sends the authentication steps. A virtual thread that waits for it blocks no other one. */
	private final ReentrantLock turn = new ReentrantLock();

	/**
	 * By item name. Only the synchronized methods use the map, because an execution without the turn also changes it: at an
	 * end, and after its longest wait.
	 */
	private final Map<String, KeptValue> values = new HashMap<>();

	/** @param clock gives the time for the start and for the end of a lifetime */
	public RunKeptValues(InstantSource clock) {
		this.clock = clock;
	}

	/**
	 * The kept values for 1 execution of a node. The object is for the thread of this execution. It remembers the values
	 * that the execution used, so its {@link KeptValues#end()} ends only these values, and a newer value of another
	 * execution stays.
	 * <p>
	 * 1 send of the authentication steps at a time goes out for the connector. The next execution waits for it, and then it
	 * gets the values that this send kept.
	 * <p>
	 * {@link KeptValues#use} throws a {@link CancellationException} when the thread is interrupted while it waits, or before
	 * the wait. The execution then sends no authentication step, and the interrupt flag of the thread stays set.
	 *
	 * @param longestWait the longest time that the execution waits for the send of another execution: the time limit of the
	 *                    connector. After this time, the execution sends the authentication steps itself.
	 */
	public KeptValues forExecution(Duration longestWait) {
		return new Execution(longestWait);
	}

	/** Also removes each value whose lifetime has ended, because no execution can use it again. */
	private synchronized Map<String, KeptValue> validValues(Set<String> items) {
		Instant now = clock.instant();
		values.values().removeIf(kept -> !kept.end().isAfter(now));
		Map<String, KeptValue> valid = new HashMap<>(values);
		valid.keySet().retainAll(items);
		return valid;
	}

	/**
	 * Keeps the new values, but none of them when the connector then has more characters of kept values than the values of
	 * the step items of 1 request can have. Thus a run cannot fill the memory with the values of many step items, and the
	 * valid values of a request are never above that limit.
	 */
	private synchronized void keep(Map<String, KeptValue> newValues) {
		Map<String, KeptValue> all = new HashMap<>(values);
		all.putAll(newValues);
		long characters = all.values().stream().mapToLong(kept -> kept.value().length()).sum();
		if (characters <= ResponsePath.MAX_VALUE_CHARACTERS) {
			values.putAll(newValues);
		}
	}

	/** Removes each of these values only while it is still the kept one. */
	private synchronized void remove(Map<String, KeptValue> used) {
		used.forEach(values::remove);
	}

	/** The kept values as 1 execution of a node sees them. */
	private final class Execution implements KeptValues {

		private final Duration longestWait;

		/** The values that the last send got or kept, by item name: the ones that an end of this execution ends. */
		private final Map<String, KeptValue> used = new HashMap<>();

		Execution(Duration longestWait) {
			this.longestWait = longestWait;
		}

		@Override
		public <T> T use(Set<String> items, Send<T> send) {
			used.clear();
			boolean hasTheTurn = waitForTheTurn();
			try {
				used.putAll(validValues(items));
				Map<String, String> valid = new HashMap<>();
				used.forEach((item, kept) -> valid.put(item, kept.value()));
				NewValues newValues = new NewValues();
				T result = send.send(valid, newValues);
				keep(newValues.taken);
				used.putAll(newValues.taken);
				return result;
			}
			finally {
				if (hasTheTurn) {
					turn.unlock();
				}
			}
		}

		@Override
		public void end() {
			remove(used);
			used.clear();
		}

		/** @return {@code false} after the longest wait, when the send of another execution still has the turn */
		private boolean waitForTheTurn() {
			try {
				return turn.tryLock(longestWait.toNanos(), TimeUnit.NANOSECONDS);
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw new CancellationException(
						"The thread was interrupted before its turn to send the authentication steps.");
			}
		}

	}

	/** Takes the values of 1 send. The other executions get them only after the send, because it can still drop them. */
	private final class NewValues implements KeptValues.Keep {

		private final Map<String, KeptValue> taken = new HashMap<>();

		private boolean dropped;

		@Override
		public void value(String item, String value, int lifetimeSeconds) {
			if (!dropped) {
				taken.put(item, new KeptValue(value, clock.instant().plusSeconds(lifetimeSeconds)));
			}
		}

		@Override
		public void drop() {
			dropped = true;
			taken.clear();
		}

	}

	/**
	 * @param value the text that the authentication step gave to the item
	 * @param end   the end of its lifetime
	 */
	private record KeptValue(String value, Instant end) {

		/** Only the end: a log line can show the text of a record, and the value can be a credential. */
		@Override
		public String toString() {
			return "KeptValue[end=" + end + "]";
		}

	}

}
