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
 * 1 object for 1 connector in 1 run. The key is only the item name, and 2 connectors can have the same invoker: a
 * shared object would send the token of one connector to the address of the other one.
 */
public final class RunKeptValues {

	private final InstantSource clock;

	private final ReentrantLock turn = new ReentrantLock();

	/**
	 * Only the synchronized methods use it, because an execution without the turn changes it too: at an end, and after
	 * its longest wait.
	 */
	private final Map<String, KeptValue> values = new HashMap<>();

	public RunKeptValues(InstantSource clock) {
		this.clock = clock;
	}

	/**
	 * A new object for each execution: its {@link KeptValues#end()} ends only the values that this execution used, and
	 * not a newer one of another execution.
	 */
	public KeptValues forExecution(Duration longestWait) {
		return new Execution(longestWait);
	}

	private synchronized Map<String, KeptValue> validValues(Set<String> items) {
		Instant now = clock.instant();
		values.values().removeIf(kept -> !kept.end().isAfter(now));
		Map<String, KeptValue> valid = new HashMap<>(values);
		valid.keySet().retainAll(items);
		return valid;
	}

	/**
	 * Keeps none of them above the limit: many step items could fill the memory, and the valid values of 1 request
	 * could go above its limit.
	 */
	private synchronized void keep(Map<String, KeptValue> newValues) {
		Map<String, KeptValue> all = new HashMap<>(values);
		all.putAll(newValues);
		long characters = all.values().stream().mapToLong(kept -> kept.value().length()).sum();
		if (characters <= ResponsePath.MAX_VALUE_CHARACTERS) {
			values.putAll(newValues);
		}
	}

	private synchronized void remove(Map<String, KeptValue> used) {
		used.forEach(values::remove);
	}

	private final class Execution implements KeptValues {

		private final Duration longestWait;

		private final Map<String, KeptValue> used = new HashMap<>();

		Execution(Duration longestWait) {
			this.longestWait = longestWait;
		}

		@Override
		public <T> T use(Set<String> items, Send<T> send) {
			used.clear();
			// Without the turn after the longest wait, the execution sends the steps anyway.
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

	/** The other executions get these values only after the send, because the send can still drop them. */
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

	private record KeptValue(String value, Instant end) {

		/** Without the value, which can be a credential: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "KeptValue[end=" + end + "]";
		}

	}

}
