package io.opencelium.execution.authentication;

import java.util.HashMap;
import java.util.Map;

/**
 * For the pages of 1 list, or the requests of 1 divided list, in 1 execution of a node: without it, a step whose values
 * have no lifetime would go out again for each of them.
 */
public final class PageStepValues {

	private final Map<String, String> values = new HashMap<>();

	private boolean repeatedAfterUnauthorized;

	Map<String, String> with(Map<String, String> kept) {
		Map<String, String> all = new HashMap<>(values);
		// The kept values last, because another execution can have a newer one.
		all.putAll(kept);
		return all;
	}

	void add(String item, String value) {
		values.put(item, value);
	}

	void end() {
		values.clear();
	}

	/** {@code true} only 1 time for each page or request of a divided list: all its tries share this repeat. */
	boolean takeTheRepeatAfterUnauthorized() {
		boolean permitted = hasTheRepeatAfterUnauthorized();
		repeatedAfterUnauthorized = true;
		return permitted;
	}

	boolean hasTheRepeatAfterUnauthorized() {
		return !repeatedAfterUnauthorized;
	}

	public void nextPage() {
		repeatedAfterUnauthorized = false;
	}

	/** Only the number, because a value can be a credential. */
	@Override
	public String toString() {
		return "PageStepValues[values=" + values.size() + "]";
	}

}
