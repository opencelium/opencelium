package io.opencelium.execution.authentication;

import java.util.HashMap;
import java.util.Map;

import io.opencelium.common.connector.KeptValues;

/**
 * The values of the step items that the pages of 1 list share, for 1 execution of a node. {@link KeptValues} keeps a value
 * only when it has a lifetime. This object has each other value, so that the authentication steps go out 1 time for all
 * pages. A page uses these values as it uses the kept ones: after the status code 401, the authentication steps go out
 * again.
 * <p>
 * The object is for the thread of the execution, and it lives until the last page. The values can be credentials. They are
 * only in the memory, and no text of the object shows them.
 */
public final class PageStepValues {

	private final Map<String, String> values = new HashMap<>();

	/**
	 * @param kept the valid kept values by item name. A kept value comes before a value of this object, because another
	 *             execution can have a newer one.
	 * @return the value of each step item that needs no authentication step, by item name
	 */
	Map<String, String> with(Map<String, String> kept) {
		Map<String, String> all = new HashMap<>(values);
		all.putAll(kept);
		return all;
	}

	/** @param value the value that the response to an authentication step gave to the item, without a lifetime */
	void add(String item, String value) {
		values.put(item, value);
	}

	/** Removes each value, because the external system did not accept 1 of them. */
	void end() {
		values.clear();
	}

	/** Only the number of the values, because a value can be a credential. */
	@Override
	public String toString() {
		return "PageStepValues[values=" + values.size() + "]";
	}

}
