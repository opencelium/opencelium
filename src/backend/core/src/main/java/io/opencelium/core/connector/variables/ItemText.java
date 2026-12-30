package io.opencelium.core.connector.variables;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import io.opencelium.core.connector.values.TextsAfterRequest;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;
import io.opencelium.execution.reference.ConnectorValuePart;

record ItemText(String item, boolean isPublic, boolean isDefaultValue, List<ConnectorValuePart> parts,
		List<String> names) {

	ItemText {
		parts = List.copyOf(parts);
		names = List.copyOf(names);
	}

	static ItemText read(InvokerItem item, TextsAfterRequest request) {
		List<ConnectorValuePart> parts = new ArrayList<>();
		List<String> names = new ArrayList<>();
		for (ConnectorValuePart part : ConnectorValuePart.readText(request.texts().get(item.name()))) {
			parts.add(part);
			if (part instanceof ConnectorValuePart.GlobalVariable(String name)) {
				names.add(name);
			}
		}
		return new ItemText(item.name(), item.access() == ItemAccess.PUBLIC,
				request.itemsWithDefaultValue().contains(item.name()), parts, names);
	}

	boolean hasIncorrectReference() {
		return parts.stream().anyMatch(ConnectorValuePart.Incorrect.class::isInstance);
	}

	/// Core puts in each value 1 time and reads nothing in it: a value can look like a reference or a placeholder.
	String filledWith(Map<String, ConnectorGlobalVariable> variables) {
		return parts.stream().map(part -> switch (part) {
			case ConnectorValuePart.Text(String text) -> text;
			case ConnectorValuePart.GlobalVariable(String name)
					when variables.get(name) instanceof ConnectorGlobalVariable.Text(String value) -> value;
			case ConnectorValuePart.GlobalVariable _, ConnectorValuePart.Incorrect _ ->
				throw new IllegalStateException("A reference of the item " + item + " has no value.");
		}).collect(Collectors.joining());
	}

	/// Without the parts and the names: a protected value is a credential.
	@Override
	public String toString() {
		return "ItemText[item=" + item + "]";
	}

}
