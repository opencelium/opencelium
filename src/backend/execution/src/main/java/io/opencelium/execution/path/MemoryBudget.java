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

/** Gives memory in the order of the calls, so that later calls for less cannot overtake a call for much for ever. */
public final class MemoryBudget implements AutoCloseable {

	private final ReentrantLock lock = new ReentrantLock();

	/** An array deque loses all calls when the JVM has no memory for a larger array, and nothing would wake them. */
	private final Deque<Condition> waiting = new LinkedList<>();

	private final Set<SharedValue<?>> sharedValues = new LinkedHashSet<>();

	private long sharedBytes;

	private long maxBytes;

	private long freeBytes;

	private boolean closed;

	public MemoryBudget(long maxBytes) {
		this.maxBytes = maxBytes;
		this.freeBytes = maxBytes;
	}

	long maxBytes() {
		lock.lock();
		try {
			return maxBytes;
		}
		finally {
			lock.unlock();
		}
	}

	public long usedBytes() {
		lock.lock();
		try {
			return maxBytes - freeBytes;
		}
		finally {
			lock.unlock();
		}
	}

	/** Call it before the first {@link #take}: a user can read {@link #maxBytes()} 1 time and keep the number. */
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

	<V> SharedValue<V> sharedValue() {
		return new SharedValue<>();
	}

	/** Take all memory in 1 call: callers that hold memory and wait for more can wait for each other for ever. */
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

	@Override
	public void close() {
		lock.lock();
		try {
			closed = true;
			wakeTheFirstCall();
		}
		finally {
			lock.unlock();
		}
	}

	/**
	 * To be called with the lock, by the first call. The uses of a shared value can follow each other without a gap, so
	 * the second loop also ends the oldest values in use: no later work gets them, and the call waits only for the work
	 * before it.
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

	/** With the lock. Each call that ends wakes the next one, so after {@link #close()} this ends all that wait. */
	private void wakeTheFirstCall() {
		if (!waiting.isEmpty()) {
			waiting.getFirst().signal();
		}
	}

	public final class Portion implements AutoCloseable {

		private final List<SharedValue<?>> made = new ArrayList<>();

		private long bytes;

		private boolean givenBack;

		private Portion(long bytes) {
			this.bytes = bytes;
		}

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

	final class SharedValue<V> implements AutoCloseable {

		private V value;

		private long bytes;

		private int users;

		private boolean ended;

		private boolean closed;

		private SharedValue() {
		}

		/** Only a hint: a call of {@link MemoryBudget#take} can end the value at once. */
		boolean isPresent() {
			lock.lock();
			try {
				return value != null && !ended;
			}
			finally {
				lock.unlock();
			}
		}

		/** The caller must call {@link #release()} after its use of a value that it got. */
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

		/** The close of {@code maker} ends this use, so the caller must not call {@link #release()} for it. */
		boolean keep(V newValue, long newBytes, Portion maker) {
			lock.lock();
			try {
				if (closed || value != null || newBytes < 0 || newBytes > maker.bytes) {
					return false;
				}
				// These 2 steps come first, because they can fail when the JVM has no memory. The portion then still
				// has all its memory, and a place without a value changes nothing in the set.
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

		/** To be called with the lock, after the place has left {@link MemoryBudget#sharedValues}. */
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
