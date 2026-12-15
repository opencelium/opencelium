package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** The result of the rules of a change of the values of a connector. */
public sealed interface ValueChange {

	/**
	 * The values after the change obey the value rules.
	 *
	 * @param publicValues the text of each public item after the change, by item name, also a default of the invoker
	 * @param newSecrets   each value that goes to the secret storage as a new secret, by item name: a new text of a
	 *                     protected item, and the stored text of an item that is protected now and that the body does
	 *                     not name
	 * @param keptSecrets  the name of each item whose stored secret stays
	 */
	record Accepted(Map<String, String> publicValues, Map<String, String> newSecrets, Set<String> keptSecrets)
			implements ValueChange {

	}

	/**
	 * At least 1 item breaks a value rule, or the change does not give a kept credential again.
	 *
	 * @param errors 1 error for each item that breaks a rule
	 */
	record Refused(List<ValueError> errors) implements ValueChange {

	}

}
