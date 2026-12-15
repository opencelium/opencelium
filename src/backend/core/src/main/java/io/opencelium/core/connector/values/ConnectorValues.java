package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import io.opencelium.core.invoker.items.InvokerItem;

/** The value rules of the make of a connector, against the items of its invoker. */
@Component
public final class ConnectorValues {

	public ConnectorValues() {
	}

	/**
	 * Examines the values of the body of a make against the items of the invoker.
	 *
	 * @param items  the items of the invoker
	 * @param values the values of the body, by item name, as the JSON form gives them: a {@link String} for a JSON
	 *               text, and each other value, also {@code null}, is no text; empty when the body has none
	 * @return the values that core keeps, or each item that breaks a rule
	 */
	public ValueCheck check(List<InvokerItem> items, Map<String, ?> values) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
