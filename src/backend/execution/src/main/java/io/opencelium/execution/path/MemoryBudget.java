package io.opencelium.execution.path;

import java.util.Optional;
import java.util.concurrent.CancellationException;

/**
 * A fixed amount of memory that work at the same time shares. Work takes the memory that it needs before it starts, and
 * it gives the memory back when it has ended, so all work together never has more than the budget. The budget only
 * counts: it does not allocate and does not measure memory, and it does not know what the memory is for.
 * <p>
 * When the memory is not free, the caller waits. The budget gives the memory in the order of the calls. So a call for
 * much memory is not overtaken again and again by later calls for less, also when their memory is free.
 * <p>
 * A caller takes all its memory in 1 call. A caller that holds memory and waits for more can wait for ever, because the
 * other callers can do the same.
 */
public final class MemoryBudget implements AutoCloseable {

	/** @param maxBytes the most memory that all callers have at the same time, in bytes */
	public MemoryBudget(long maxBytes) {
		throw new UnsupportedOperationException();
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
		throw new UnsupportedOperationException();
	}

	/** Ends each wait, and the budget gives no memory after that. A caller that has memory still gives it back. */
	@Override
	public void close() {
		throw new UnsupportedOperationException();
	}

	/** The memory that 1 call of {@link MemoryBudget#take} took. */
	static final class Portion implements AutoCloseable {

		private Portion() {
		}

		/** Gives the memory back. A second call has no effect. */
		@Override
		public void close() {
			throw new UnsupportedOperationException();
		}

	}

}
