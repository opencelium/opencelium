package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;

import io.opencelium.core.invoker.items.InvokerItem;

/**
 * The merge of the body of a change of the values into the stored values of a connector, and then the value rules of a
 * make over all values after the merge.
 */
final class ChangeRules {

	private ChangeRules() {
	}

	/**
	 * @param items  the items that the invoker has now, with the default values
	 * @param stored the values that core keeps for the connector
	 * @param body   the values of the body by item name, as the JSON form gives them: a {@link String} for a text,
	 *               {@code null} to remove the value, and each other value breaks a rule
	 * @return the place of each value after the change, or each item that breaks a rule: first the entries of the body
	 *         in the order of the body, then the missing items in the order of the invoker
	 */
	static ValueChange apply(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		throw new UnsupportedOperationException();
	}

}
