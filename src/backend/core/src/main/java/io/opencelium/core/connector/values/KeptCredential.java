package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;

import io.opencelium.core.invoker.items.InvokerItem;

/**
 * The rule of a kept credential: a change by an OpenCelium user who is not the owner that changes a public value or
 * turns the TLS certificate check off must give each kept credential again.
 */
final class KeptCredential {

	private KeptCredential() {
	}

	/**
	 * @param items        the items that the invoker has now
	 * @param stored       the values that core keeps for the connector before the change
	 * @param body         the values of the body by item name; a text and {@code null} both give an item again
	 * @param publicAfter  the text of each public item after the change, by item name
	 * @param owner        {@code true} when the sender of the change is the owner of the connector
	 * @param tlsTurnedOff {@code true} when the stored TLS certificate check is on and the change turns it off
	 * @return 1 error for each kept credential that the body does not give again, in the order of the invoker; empty
	 *         when the rule does not apply
	 */
	static List<ValueError> missing(List<InvokerItem> items, StoredValues stored, Map<String, ?> body,
			Map<String, String> publicAfter, boolean owner, boolean tlsTurnedOff) {
		throw new UnsupportedOperationException();
	}

}
