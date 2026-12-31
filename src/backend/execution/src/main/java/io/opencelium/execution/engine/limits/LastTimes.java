package io.opencelium.execution.engine.limits;

import java.util.OptionalLong;

/// The times of the last requests that went out, in their order. It keeps no more than `most` of them.
final class LastTimes {

	private static final int FIRST_LENGTH = 16;

	private final int most;

	/// A ring, which grows only as far as the requests need.
	private long[] times;

	private int oldest;

	private int size;

	LastTimes(int most) {
		this.most = most;
		this.times = new long[Math.min(FIRST_LENGTH, most)];
	}

	void add(long time) {
		if (size == times.length && times.length < most) {
			grow();
		}
		// In a full ring, this is the place of the oldest time.
		times[indexOf(size)] = time;
		if (size < times.length) {
			size++;
		}
		else {
			oldest = indexOf(1);
		}
	}

	/// The time that has `number - 1` later ones. Empty with less times.
	OptionalLong fromTheNewest(int number) {
		return number > size ? OptionalLong.empty() : OptionalLong.of(times[indexOf(size - number)]);
	}

	/// Removes 1 of the times with this value, and nothing when the ring dropped it before.
	void remove(long time) {
		for (int i = size - 1; i >= 0; i--) {
			if (times[indexOf(i)] == time) {
				for (int later = i + 1; later < size; later++) {
					times[indexOf(later - 1)] = times[indexOf(later)];
				}
				size--;
				return;
			}
		}
	}

	private int indexOf(int position) {
		return (oldest + position) % times.length;
	}

	private void grow() {
		long[] larger = new long[Math.min(times.length * 2, most)];
		for (int i = 0; i < size; i++) {
			larger[i] = times[indexOf(i)];
		}
		times = larger;
		oldest = 0;
	}

}
