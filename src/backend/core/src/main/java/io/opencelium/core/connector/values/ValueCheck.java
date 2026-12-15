package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;

/** The result of the examination of the values of a make. */
public sealed interface ValueCheck {

	/**
	 * Each value obeys the value rules.
	 *
	 * @param publicValues    the value of each public item, by item name, with the default of the invoker for a public
	 *                        item without a value
	 * @param protectedValues the value of each protected item with a value, by item name
	 */
	record Accepted(Map<String, String> publicValues, Map<String, String> protectedValues) implements ValueCheck {

	}

	/**
	 * At least 1 item breaks a value rule.
	 *
	 * @param errors 1 error for each item that breaks a rule
	 */
	record Refused(List<ValueError> errors) implements ValueCheck {

	}

}
