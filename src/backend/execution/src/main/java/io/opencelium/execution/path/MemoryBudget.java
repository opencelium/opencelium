package io.opencelium.execution.path;

import java.util.Deque;
import java.util.LinkedList;
import java.util.Optional;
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
 */
public final class MemoryBudget implements AutoCloseable {

	private final ReentrantLock lock = new ReentrantLock();

	/**
	 * The calls that wait, in their order. Only the first one can get memory, so a change wakes only that one. It is a
	 * linked list, because a deque with an array loses all its elements when the JVM has no memory for a larger array, and
	 * nothing would then wake the calls.
	 */
	private final Deque<Condition> waiting = new LinkedList<>();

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
		throw new UnsupportedOperationException();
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

	/**
	 * Takes memory, and waits for it when it is not free or when an earlier call still waits. A call that ends without
	 * memory is no longer in the order of the calls.
	 *
	 * @param bytes        the memory, in bytes
	 * @param timeoutNanos the longest wait, in nanoseconds; 0 for no wait, {@link Long#MAX_VALUE} for no limit of the
	 *                     wait
	 * @return the memory, which the caller gives back with {@link Portion#close()}; empty when the wait has ended
	 *         before the memory was free, and at once when the memory is more than the full budget
	 * @throws InterruptedException  when the waiting thread is interrupted
	 * @throws CancellationException when {@link #close()} ends the wait, and for each call after it
	 */
	Optional<Portion> take(long bytes, long timeoutNanos) throws InterruptedException {
		Condition call = lock.newCondition();
		lock.lock();
		try {
			waiting.addLast(call);
			long remainingNanos = timeoutNanos;
			while (!closed && (waiting.peekFirst() != call || bytes > freeBytes)) {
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

	/** To be called with the lock, when memory comes back, when another call becomes the first one, and at the close. */
	private void wakeTheFirstCall() {
		if (!waiting.isEmpty()) {
			waiting.getFirst().signal();
		}
	}

	/** The memory that 1 call of {@link MemoryBudget#take} took. */
	final class Portion implements AutoCloseable {

		private final long bytes;

		private boolean givenBack;

		private Portion(long bytes) {
			this.bytes = bytes;
		}

		/** Gives the memory back. A second call has no effect. */
		@Override
		public void close() {
			lock.lock();
			try {
				if (!givenBack) {
					givenBack = true;
					freeBytes += bytes;
					wakeTheFirstCall();
				}
			}
			finally {
				lock.unlock();
			}
		}

	}

}
