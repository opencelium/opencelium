package io.opencelium.execution.authentication;

import java.util.HashMap;
import java.util.Map;

/**
 * For the pages of 1 list in 1 execution of a node: without it, a step whose values have no lifetime would go out again
 * for each page.
 */
public final class PageStepValues {

	private final Map<String, String> values = new HashMap<>();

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

	public void nextPage() {
		throw new UnsupportedOperationException();
	}

	/** Only the number, because a value can be a credential. */
	@Override
	public String toString() {
		return "PageStepValues[values=" + values.size() + "]";
	}

}
