package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The names of 1 kind in use in a conversion, for example the names of the items or the IDs of the operations, and the
 * search for a free name. A name that no other name has stays as it is. Else it gets {@code _} and the lowest number
 * from 2 that no name has, and a base name that is too long for its number is cut at its end, so that the name with its
 * number has the largest length at most. A name is never taken away, so the name of a part of the old file never
 * changes, also when that part comes later in the file than the part that needs a new name.
 * <p>
 * The cut depends on the number of digits of the number, so 2 base names that differ only after the cut have the same
 * names for some numbers. A search that keeps 1 counter for each base name would start again at 2 for each of these base
 * names, and a file with many of them would cost a number of tries that grows with the square of their count. So the
 * search keeps its counters for the stem and not for the base name: the stem is the part of the base name that a name
 * keeps for a number of a given number of digits. For each number of digits and each stem, the counter is the lowest
 * number that can be free. The names in use only grow, so each number below a counter is in use, and no later search
 * tries it again. A name in use has 1 stem and 1 number, so a search passes it once at most, and the tries of all
 * searches together are at most the number of names in use plus the number of digit counts that each search visits. A
 * conversion makes 1 object for each kind of name. It is not safe for use by several threads.
 */
final class FreeNames {

	/** The last number of a number with 1 digit. */
	private static final long LAST_ONE_DIGIT = 9;

	private final int maxLength;

	private final Set<String> inUse = new HashSet<>();

	/**
	 * For each number of digits, from 1 (index 0), the counter of each stem: the lowest number with this many digits
	 * that can be free. A number above the last number of its digits means that the stem has no free number with this
	 * many digits.
	 */
	private final List<Map<String, Long>> counters = new ArrayList<>();

	/**
	 * @param maxLength the largest number of characters of a name; a base name with a number is cut at its end so that
	 *                  the name with its number has this length at most
	 */
	FreeNames(int maxLength) {
		this.maxLength = maxLength;
	}

	/** Takes a name that the old file has, so that no new name is the same. */
	void reserve(String name) {
		inUse.add(name);
	}

	/**
	 * @param base a name with at most the largest length
	 * @return the base, or else the base, cut when it is too long for its number, with {@code _} and the lowest number
	 *         from 2 that no name has; the name is in use from now on
	 */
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

	/** @return the part of the base that a name with a number of this many digits keeps */
	private String stem(String base, int digits) {
		int suffixLength = 1 + digits;
		return base.substring(0, Math.max(0, Math.min(base.length(), maxLength - suffixLength)));
	}

}
