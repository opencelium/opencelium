package io.opencelium.core.connector.variables;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.core.connector.values.TextsAfterRequest;
import io.opencelium.core.connector.values.ValueProblem;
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
		return read(item, request.texts().get(item.name()), request.itemsWithDefaultValue().contains(item.name()));
	}

	/// A stored text is never an unconfirmed default value: a make and a change refuse a reference in one.
	static ItemText readStored(InvokerItem item, String text) {
		return read(item, text, false);
	}

	private static ItemText read(InvokerItem item, String text, boolean isDefaultValue) {
		List<ConnectorValuePart> parts = new ArrayList<>();
		List<String> names = new ArrayList<>();
		for (ConnectorValuePart part : ConnectorValuePart.readText(text)) {
			parts.add(part);
			if (part instanceof ConnectorValuePart.GlobalVariable(String name)) {
				names.add(name);
			}
		}
		return new ItemText(item.name(), item.access() == ItemAccess.PUBLIC, isDefaultValue, parts, names);
	}

	boolean hasIncorrectReference() {
		return parts.stream().anyMatch(ConnectorValuePart.Incorrect.class::isInstance);
	}

	Optional<ValueProblem> problem(boolean tooMany, Map<String, ConnectorGlobalVariable> variables) {
		if (hasIncorrectReference()) {
			return Optional.of(ValueProblem.INVALID_REFERENCE);
		}
		if (names.isEmpty()) {
			return Optional.empty();
		}
		// An editor of the invoker chooses its default values and its hosts. Without the confirmation, that editor
		// could send the value of a global variable of the sender to an own host.
		if (isDefaultValue) {
			return Optional.of(ValueProblem.UNCONFIRMED_REFERENCE);
		}
		if (tooMany) {
			return Optional.of(ValueProblem.TOO_MANY_REFERENCES);
		}
		return names.stream().allMatch(name -> canUse(name, variables)) ? Optional.empty()
				: Optional.of(ValueProblem.GLOBAL_VARIABLE_NOT_USABLE);
	}

	/// A public value is in addresses, responses and job messages, so a secret must never get into one. A name without
	/// an answer is not usable: a change of the connector can come between the read of its names and of its texts.
	boolean canUse(String name, Map<String, ConnectorGlobalVariable> variables) {
		return switch (variables.get(name)) {
			case ConnectorGlobalVariable.Text _, ConnectorGlobalVariable.AboveLimit _ -> isPublic;
			case ConnectorGlobalVariable.Secret _ -> !isPublic && isOneReference();
			case ConnectorGlobalVariable.NotUsable _ -> false;
			case null -> false;
		};
	}

	Optional<ConnectorGlobalVariable.Secret> secretIn(Map<String, ConnectorGlobalVariable> variables) {
		return !isPublic && isOneReference()
				&& variables.get(names.getFirst()) instanceof ConnectorGlobalVariable.Secret secret
						? Optional.of(secret) : Optional.empty();
	}

	private boolean isOneReference() {
		return parts.size() == 1 && names.size() == 1;
	}

	String filledWith(Map<String, ConnectorGlobalVariable> variables) {
		return filledWith(variables, Long.MAX_VALUE)
			.orElseThrow(() -> new IllegalStateException("A value of the item " + item + " has no text."));
	}

	/// Empty above the limit, so that the full text is not in memory: 100 references can have the same large value.
	/// Core puts in each value 1 time and reads nothing in it: a value can look like a reference or a placeholder.
	Optional<String> filledWith(Map<String, ConnectorGlobalVariable> variables, long maxCharacters) {
		StringBuilder filled = new StringBuilder();
		for (ConnectorValuePart part : parts) {
			String text = switch (part) {
				case ConnectorValuePart.Text(String plain) -> plain;
				case ConnectorValuePart.GlobalVariable(String name)
						when variables.get(name) instanceof ConnectorGlobalVariable.Text(String value, _) -> value;
				case ConnectorValuePart.GlobalVariable(String name)
						when variables.get(name) instanceof ConnectorGlobalVariable.AboveLimit -> null;
				case ConnectorValuePart.GlobalVariable _, ConnectorValuePart.Incorrect _ ->
					throw new IllegalStateException("A reference of the item " + item + " has no value.");
			};
			if (text == null || text.length() > maxCharacters - filled.length()) {
				return Optional.empty();
			}
			filled.append(text);
		}
		return Optional.of(filled.toString());
	}

	/// Without the parts and the names: a protected value is a credential.
	@Override
	public String toString() {
		return "ItemText[item=" + item + "]";
	}

}
