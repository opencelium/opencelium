package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;

/// The rules of the values and the rules of the references must both use these texts: with a second calculation, core
/// could store a text that nobody examined. `texts` also has the new protected values, which are credentials, but no
/// value that stays in the secret storage.
public record TextsAfterRequest(Map<String, String> texts, Set<String> itemsWithDefaultValue) {

	public TextsAfterRequest {
		// Not Map.copyOf: it is very slow with many item names of 1 hash code, which an OpenCelium user can choose.
		texts = Collections.unmodifiableMap(new LinkedHashMap<>(texts));
		itemsWithDefaultValue = Collections.unmodifiableSet(new LinkedHashSet<>(itemsWithDefaultValue));
	}

	static TextsAfterRequest ofMake(List<InvokerItem> items, Map<String, ?> values) {
		return textsOf(items, item -> values.get(item.name()), item -> !values.containsKey(item.name()));
	}

	/// Without an item whose value stays in the secret storage: core reads no secret for a change.
	static TextsAfterRequest ofChange(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		List<InvokerItem> readable = items.stream().filter(item -> !keepsSecret(item, stored, body)).toList();
		Function<InvokerItem, @Nullable Object> valueOf = item -> body.containsKey(item.name())
				? body.get(item.name()) : stored.texts().get(item.name());
		return textsOf(readable, valueOf, item -> valueOf.apply(item) == null);
	}

	static boolean keepsSecret(InvokerItem item, StoredValues stored, Map<String, ?> body) {
		return !body.containsKey(item.name()) && stored.secretItems().contains(item.name());
	}

	private static TextsAfterRequest textsOf(List<InvokerItem> items, Function<InvokerItem, @Nullable Object> valueOf,
			Predicate<InvokerItem> takesDefaultValue) {
		Map<String, String> texts = new LinkedHashMap<>();
		Set<String> itemsWithDefaultValue = new LinkedHashSet<>();
		for (InvokerItem item : items) {
			if (item.access() == ItemAccess.PUBLIC && item.defaultValue() != null && takesDefaultValue.test(item)) {
				texts.put(item.name(), item.defaultValue());
				itemsWithDefaultValue.add(item.name());
			}
			else if (item.access() != ItemAccess.PRIVATE && valueOf.apply(item) instanceof String text) {
				texts.put(item.name(), text);
			}
		}
		return new TextsAfterRequest(texts, itemsWithDefaultValue);
	}

	/// Only the count: a log line can show the text of a record.
	@Override
	public String toString() {
		return "TextsAfterRequest[texts=" + texts.size() + "]";
	}

}
