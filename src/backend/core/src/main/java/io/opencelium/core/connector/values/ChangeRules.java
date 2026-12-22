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

/**
 * The merge of the body of a change of the values into the stored values of a connector, and then the value rules of a
 * make over all values after the merge.
 * <p>
 * A text of the body replaces the value of its item, and {@code null} removes it. An item that the body does not name
 * keeps its value. A value in the secret storage stays there, also when the invoker marks its item as public now. A new
 * text follows the access that its item has now, and the old secret of that item is not kept. The stored text of an item
 * that is protected now moves into the secret storage. A stored value of an item that the invoker no longer has, or that
 * is private now, is in no part of the result. The result also tells whether the body gives each kept credential again.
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
		Map<String, InvokerItem> itemsByName = new LinkedHashMap<>();
		items.forEach(item -> itemsByName.put(item.name(), item));
		List<ValueError> errors = new ArrayList<>();
		Set<String> refusedEntries = new HashSet<>();
		for (Map.Entry<String, ?> entry : body.entrySet()) {
			ValueProblem problem = entryProblem(itemsByName.get(entry.getKey()), entry.getValue());
			if (problem != null) {
				errors.add(new ValueError(entry.getKey(), problem));
				refusedEntries.add(entry.getKey());
			}
		}
		Map<String, String> publicValues = new LinkedHashMap<>();
		Map<String, String> newSecrets = new LinkedHashMap<>();
		Set<String> keptSecrets = new LinkedHashSet<>();
		List<ValueError> missing = new ArrayList<>();
		for (InvokerItem item : items) {
			String name = item.name();
			if (item.access() == ItemAccess.PRIVATE || refusedEntries.contains(name)) {
				continue;
			}
			String text;
			if (body.containsKey(name)) {
				// An entry that is no text and no null broke a rule above, so the cast holds.
				text = (String) body.get(name);
			}
			else if (stored.secretItems().contains(name)) {
				keptSecrets.add(name);
				continue;
			}
			else {
				text = stored.texts().get(name);
			}
			if (text != null) {
				(item.access() == ItemAccess.PUBLIC ? publicValues : newSecrets).put(name, text);
			}
			else if (item.access() == ItemAccess.PUBLIC && item.defaultValue() != null) {
				publicValues.put(name, item.defaultValue());
			}
			else if (item.required()) {
				missing.add(new ValueError(name, ValueProblem.MISSING_VALUE));
			}
		}
		errors.addAll(missing);
		return errors.isEmpty()
				? new ValueChange.Accepted(publicValues, newSecrets, keptSecrets, List.of(),
						KeptCredential.givesEachKeptCredential(items, stored, body))
				: new ValueChange.Refused(errors);
	}

	/**
	 * The rules of a body entry are those of a make, except that {@code null} is a valid value of a public or a
	 * protected item: it removes the value.
	 *
	 * @param item  the item of the invoker with the name of the entry; {@code null} when the invoker has none
	 * @param value the value of the entry as the JSON form gives it
	 * @return the rule that the entry breaks; {@code null} when it obeys the rules
	 */
	private static ValueProblem entryProblem(InvokerItem item, Object value) {
		if (item == null) {
			return ValueProblem.UNKNOWN_ITEM;
		}
		if (value == null && item.access() != ItemAccess.PRIVATE) {
			return null;
		}
		return ConnectorValues.problemOf(item, value);
	}

}
