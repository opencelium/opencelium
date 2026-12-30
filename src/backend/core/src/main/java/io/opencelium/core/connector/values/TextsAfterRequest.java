package io.opencelium.core.connector.values;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;

/// The rules of the values and the rules of the references must both use these texts: with a second calculation, core
/// could store a text that nobody examined.
final class TextsAfterRequest {

	private TextsAfterRequest() {
	}

	static Map<String, String> ofMake(List<InvokerItem> items, Map<String, ?> values) {
		return textsOf(items, item -> values.containsKey(item.name()) ? values.get(item.name()) : defaultOf(item));
	}

	/// Without an item whose value stays in the secret storage: core reads no secret for a change.
	static Map<String, String> ofChange(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		return textsOf(items, item -> {
			if (keepsSecret(item, stored, body)) {
				return null;
			}
			Object value = body.containsKey(item.name()) ? body.get(item.name()) : stored.texts().get(item.name());
			return value == null ? defaultOf(item) : value;
		});
	}

	static boolean keepsSecret(InvokerItem item, StoredValues stored, Map<String, ?> body) {
		return !body.containsKey(item.name()) && stored.secretItems().contains(item.name());
	}

	private static Map<String, String> textsOf(List<InvokerItem> items,
			Function<InvokerItem, @Nullable Object> valueOf) {
		Map<String, String> texts = new LinkedHashMap<>();
		for (InvokerItem item : items) {
			if (item.access() != ItemAccess.PRIVATE && valueOf.apply(item) instanceof String text) {
				texts.put(item.name(), text);
			}
		}
		return texts;
	}

	private static @Nullable String defaultOf(InvokerItem item) {
		return item.access() == ItemAccess.PUBLIC ? item.defaultValue() : null;
	}

}
