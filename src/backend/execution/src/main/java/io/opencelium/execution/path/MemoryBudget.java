package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A fixed amount of memory that work at the same time shares. Work takes the memory that it needs before it starts, and
 * it gives the memory back when it has ended, so all work together never has more than the budget. The budget only
 * counts: it does not allocate and does not measure memory, and it does not know what the memory is for.
 * <p>
 * When the memory is not free, the caller waits. The budget gives the memory in the order of the calls. So a call for
 * much memory is not overtaken again and again by later calls for less, also when their memory is free. Work that must
 * never wait behind such a call has its memory from {@link #reserve}.
 * <p>
 * A caller takes all its memory in 1 call. A caller that holds memory and waits for more can wait for ever, because the
 * other callers can do the same.
 * <p>
 * A {@link SharedValue} keeps a part of the memory after the work that made it, so that later work uses the value again.
 * The call that waits first ends the values that no work uses, until its memory is free. A value in use keeps its memory
 * until the end of its last use. When the call cannot get its memory while such a value stays, no later work gets the
 * value. So the call waits only for the work that started before it, also when the uses of the value have no gap.
 */
public final class MemoryBudget implements AutoCloseable {

	private final ReentrantLock lock = new ReentrantLock();

	/**
	 * The calls that wait, in their order. Only the first one can get memory, so a change wakes only that one. It is a
	 * linked list, because a deque with an array loses all its elements when the JVM has no memory for a larger array, and
	 * nothing would then wake the calls.
	 */
	private final Deque<Condition> waiting = new LinkedList<>();

	/** The shared values that later work can use, the oldest one first. */
	private final Set<SharedValue<?>> sharedValues = new LinkedHashSet<>();

	/** The memory of {@link #sharedValues} together. */
	private long sharedBytes;

	/** The memory of the budget without the reserved memory. */
	private long maxBytes;

	private long freeBytes;

	private boolean closed;

	/** @param maxBytes the most memory that all callers have at the same time, in bytes */
	public MemoryBudget(long maxBytes) {
		this.maxBytes = maxBytes;
		this.freeBytes = maxBytes;
	}

	/** @return the most memory that 1 call of {@link #take} can get: the full budget without the reserved memory */
	long maxBytes() {
		lock.lock();
		try {
			return maxBytes;
		}
		finally {
			lock.unlock();
		}
	}

	/**
	 * Tells how much memory the callers have now, for example to see that nothing holds memory after the end of a run.
	 *
	 * @return the memory of all calls of {@link #take} that did not come back, in bytes, also the memory of the JSON values
	 *         that stay for later paths. The reserved memory does not count.
	 */
	public long usedBytes() {
		lock.lock();
		try {
			return maxBytes - freeBytes;
		}
		finally {
			lock.unlock();
		}
	}

	/**
	 * Reserves memory for the caller until the end of the budget. No call of {@link #take} gets it, so the caller uses it
	 * without a wait. The rest is the full budget for the calls of {@link #take}. A caller reserves before the first
	 * {@link #take}, because a user of the budget can read {@link #maxBytes()} only 1 time and keep the number.
	 *
	 * @param bytes the memory, in bytes
	 */
	void reserve(long bytes) {
		lock.lock();
		try {
			maxBytes -= bytes;
			freeBytes -= bytes;
		}
		finally {
			lock.unlock();
		}
	}

	/** @return a place for a value that more than 1 work uses; it has no value and no memory yet */
	<V> SharedValue<V> sharedValue() {
		return new SharedValue<>();
	}

	/**
	 * Takes memory, and waits for it when it is not free or when an earlier call still waits. When it is not free, the call
	 * ends shared values, first the ones that no work uses. A call that ends without memory is no longer in the order of the
	 * calls.
	 *
	 * @param bytes        the memory, in bytes
	 * @param timeoutNanos the longest wait, in nanoseconds; 0 for no wait, {@link Long#MAX_VALUE} for no limit of the
	 *                     wait
	 * @return the memory, which the caller gives back with {@link Portion#close()}; empty when the wait has ended
	 *         before the memory was free, and at once when the memory is more than the full budget
	 * @throws InterruptedException  when the waiting thread is interrupted
	 * @throws CancellationException when {@link #close()} ends the wait, and for each call after it
	 */
	public Optional<Portion> take(long bytes, long timeoutNanos) throws InterruptedException {
		Condition call = lock.newCondition();
		lock.lock();
		try {
			waiting.addLast(call);
			long remainingNanos = timeoutNanos;
			while (!closed && (waiting.peekFirst() != call || !isFree(bytes))) {
				if (remainingNanos <= 0 || bytes > maxBytes) {
					return Optional.empty();
				}
				remainingNanos = call.awaitNanos(remainingNanos);
			}
			if (closed) {
				throw new CancellationException("The memory budget is closed.");
			}
			Optional<Portion> portion = Optional.of(new Portion(bytes));
			freeBytes -= bytes;
			return portion;
		}
		finally {
			waiting.remove(call);
			wakeTheFirstCall();
			lock.unlock();
		}
	}

	/**
	 * Ends each wait, for all users of the budget, and the budget gives no memory after that. A caller that has memory still
	 * gives it back.
	 */
	@Override
	public void close() {
		lock.lock();
		try {
			closed = true;
			// Each call that ends wakes the next one, so this also ends all the others, and it needs no new object.
			wakeTheFirstCall();
		}
		finally {
			lock.unlock();
		}
	}

	/**
	 * To be called with the lock, by the first call. Ends the shared values that no work uses, the oldest one first, until
	 * the memory is free. The work of each portion ends, but the uses of a shared value can follow each other for ever. So
	 * this method also ends the oldest values in use, until the rest of the budget is sufficient for the call.
	 */
	private boolean isFree(long bytes) {
		if (bytes > maxBytes) {
			return false;
		}
		Iterator<SharedValue<?>> oldestFirst = sharedValues.iterator();
		while (bytes > freeBytes && oldestFirst.hasNext()) {
			SharedValue<?> shared = oldestFirst.next();
			if (shared.users == 0) {
				oldestFirst.remove();
				shared.end();
			}
		}
		oldestFirst = sharedValues.iterator();
		while (bytes > maxBytes - sharedBytes && oldestFirst.hasNext()) {
			SharedValue<?> shared = oldestFirst.next();
			oldestFirst.remove();
			shared.end();
		}
		return bytes <= freeBytes;
	}

	/**
	 * To be called with the lock, when memory comes back, when no work uses a shared value any more, when another call
	 * becomes the first one, and at the close.
	 */
	private void wakeTheFirstCall() {
		if (!waiting.isEmpty()) {
			waiting.getFirst().signal();
		}
	}

	/** The memory that 1 call of {@link MemoryBudget#take} took, without the part that a {@link SharedValue} got from it. */
	public final class Portion implements AutoCloseable {

		/** The shared values that got their memory from this portion. Each of them is in use until the portion comes back. */
		private final List<SharedValue<?>> made = new ArrayList<>();

		private long bytes;

		private boolean givenBack;

		private Portion(long bytes) {
			this.bytes = bytes;
		}

		/** Gives the memory back, and ends the use of the shared values from it. A second call has no effect. */
		@Override
		public void close() {
			lock.lock();
			try {
				if (!givenBack) {
					givenBack = true;
					freeBytes += bytes;
					// Without a new object: an OutOfMemoryError here would lose the memory of the values for ever.
					for (int i = 0; i < made.size(); i++) {
						made.get(i).release();
					}
					wakeTheFirstCall();
				}
			}
			finally {
				lock.unlock();
			}
		}

	}

	/**
	 * A place for 1 value that more than 1 work uses, for example 1 after the other. The value has its memory from the
	 * portion of the work that made it, so nobody waits for this memory. It stays until {@link #close()}, or until a call of
	 * {@link MemoryBudget#take} needs the memory. After that, later work gets no value and makes it again. The memory comes
	 * back when no work uses the value any more, and nothing takes it before that. The work that made the value uses it
	 * until its portion comes back, so the budget never gives a part of this portion to other work before its end.
	 *
	 * @param <V> the type of the value, which does not change
	 */
	final class SharedValue<V> implements AutoCloseable {

		/** {@code null} when no value has memory here. */
		private V value;

		private long bytes;

		/** The number of works that use the value now, with the one that made it. */
		private int users;

		/** {@code true} when no later work gets the value, but its memory comes back only at the end of the last use. */
		private boolean ended;

		private boolean closed;

		private SharedValue() {
		}

		/** @return {@code true} when {@link #use()} gives a value now; a call of {@link MemoryBudget#take} can end it at once */
		boolean isPresent() {
			lock.lock();
			try {
				return value != null && !ended;
			}
			finally {
				lock.unlock();
			}
		}

		/** @return the value, until the caller calls {@link #release()}; empty when the place has none */
		Optional<V> use() {
			lock.lock();
			try {
				Optional<V> used = ended ? Optional.empty() : Optional.ofNullable(value);
				users += used.isPresent() ? 1 : 0;
				return used;
			}
			finally {
				lock.unlock();
			}
		}

		/**
		 * Keeps a new value for later work. The caller calls no {@link #release()} for it, because the close of the portion
		 * ends this use.
		 *
		 * @param newValue the value
		 * @param newBytes the memory of the value, in bytes, which goes from the portion to the value
		 * @param maker    the memory of the work that made the value, which that work still has
		 * @return {@code false} when the place is closed, when a value still has memory here, also one that no later work
		 *         gets, and when the portion does not have this memory. The portion then keeps all its memory.
		 */
		boolean keep(V newValue, long newBytes, Portion maker) {
			lock.lock();
			try {
				if (closed || value != null || newBytes < 0 || newBytes > maker.bytes) {
					return false;
				}
				// The first steps, because they can fail when the JVM has no memory. The portion then still has all its memory,
				// and a place without a value and without a use changes nothing in the set.
				sharedValues.add(this);
				maker.made.add(this);
				maker.bytes -= newBytes;
				sharedBytes += newBytes;
				bytes = newBytes;
				value = newValue;
				users = 1;
				ended = false;
				return true;
			}
			finally {
				lock.unlock();
			}
		}

		/** Ends 1 use of the value. The last one gives the memory back when no later work gets the value. */
		void release() {
			lock.lock();
			try {
				users--;
				giveMemoryBackAfterTheLastUse();
				wakeTheFirstCall();
			}
			finally {
				lock.unlock();
			}
		}

		/** Ends the place. The memory comes back now, or at the end of the last use. A second call has no effect. */
		@Override
		public void close() {
			lock.lock();
			try {
				closed = true;
				if (sharedValues.remove(this)) {
					end();
				}
				wakeTheFirstCall();
			}
			finally {
				lock.unlock();
			}
		}

		/** To be called with the lock, by the one that took this place out of {@link MemoryBudget#sharedValues}. */
		private void end() {
			ended = true;
			sharedBytes -= bytes;
			giveMemoryBackAfterTheLastUse();
		}

		private void giveMemoryBackAfterTheLastUse() {
			if (ended && users == 0) {
				value = null;
				freeBytes += bytes;
				bytes = 0;
			}
		}

	}

}
