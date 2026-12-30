package io.opencelium.core.connector.values;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;

final class ChangeRules {

	private ChangeRules() {
	}

	static ValueChange apply(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		Map<String, InvokerItem> itemsByName = new LinkedHashMap<>();
		items.forEach(item -> itemsByName.put(item.name(), item));
		List<ValueError> errors = new ArrayList<>();
		Set<String> refusedEntries = new HashSet<>();
		for (Map.Entry<String, ?> entry : body.entrySet()) {
			ValueProblem problem = entryProblem(itemsByName.get(entry.getKey()), entry.getValue(),
					stored.secretItems().contains(entry.getKey()));
			if (problem != null) {
				errors.add(new ValueError(entry.getKey(), problem));
				refusedEntries.add(entry.getKey());
			}
		}
		Map<String, String> texts = TextsAfterRequest.ofChange(items, stored, body).texts();
		Map<String, String> publicValues = new LinkedHashMap<>();
		Map<String, String> references = new LinkedHashMap<>();
		Map<String, String> newSecrets = new LinkedHashMap<>();
		Set<String> keptSecrets = new LinkedHashSet<>();
		List<ValueError> missing = new ArrayList<>();
		for (InvokerItem item : items) {
			String name = item.name();
			if (item.access() == ItemAccess.PRIVATE || refusedEntries.contains(name)) {
				continue;
			}
			String text = texts.get(name);
			if (TextsAfterRequest.keepsSecret(item, stored, body)) {
				// Also for an item that is public now: a secret must never become a public value.
				keptSecrets.add(name);
			}
			else if (text != null) {
				Map<String, String> ofAProtectedItem = ConnectorValues.isOneReference(text) ? references : newSecrets;
				(item.access() == ItemAccess.PUBLIC ? publicValues : ofAProtectedItem).put(name, text);
			}
			else if (item.required()) {
				missing.add(new ValueError(name, ValueProblem.MISSING_VALUE));
			}
		}
		errors.addAll(missing);
		return errors.isEmpty()
				? new ValueChange.Accepted(publicValues, references, newSecrets, keptSecrets, List.of(), null,
						KeptCredential.givesEachKeptCredential(items, stored, body))
				: new ValueChange.Refused(errors);
	}

	private static ValueProblem entryProblem(InvokerItem item, Object value, boolean storedAsSecret) {
		if (item == null) {
			return ValueProblem.UNKNOWN_ITEM;
		}
		if (value == null && item.access() != ItemAccess.PRIVATE) {
			return null;
		}
		return ConnectorValues.problemOf(item, value, storedAsSecret);
	}

}
