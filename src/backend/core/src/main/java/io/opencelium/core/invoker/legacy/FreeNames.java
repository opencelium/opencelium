package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class FreeNames {

	private static final long LAST_ONE_DIGIT = 9;

	private final int maxLength;

	private final Set<String> inUse = new HashSet<>();

	/**
	 * For each number of digits, the next number of each stem. A counter for each base name is not enough: long names
	 * that differ only after the cut share their numbered names, and the tries would grow with the square of their
	 * count.
	 */
	private final List<Map<String, Long>> counters = new ArrayList<>();

	FreeNames(int maxLength) {
		this.maxLength = maxLength;
	}

	/**
	 * For all names of the old file, before the first {@link #claim}: a new name must not take the name of a later
	 * part.
	 */
	void reserve(String name) {
		inUse.add(name);
	}

	String claim(String base) {
		if (inUse.add(base)) {
			return base;
		}
		long first = 2;
		long last = LAST_ONE_DIGIT;
		for (int digits = 1;; digits++) {
			Map<String, Long> counter = counter(digits);
			String stem = stem(base, digits);
			for (long number = counter.getOrDefault(stem, first); number <= last; number++) {
				String name = stem + "_" + number;
				if (inUse.add(name)) {
					counter.put(stem, number + 1);
					return name;
				}
			}
			counter.put(stem, last + 1);
			first = last + 1;
			last = last * 10 + 9;
		}
	}

	private Map<String, Long> counter(int digits) {
		while (counters.size() < digits) {
			counters.add(new HashMap<>());
		}
		return counters.get(digits - 1);
	}

	private String stem(String base, int digits) {
		int suffixLength = 1 + digits;
		return base.substring(0, Math.max(0, Math.min(base.length(), maxLength - suffixLength)));
	}

}
