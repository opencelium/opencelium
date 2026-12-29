package io.opencelium.core.invoker.rules;

import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.PlaceholderText;

enum ItemKind {

	PUBLIC,

	PROTECTED,

	COMPUTED,

	STEP,

	PRIVATE_WITHOUT_TEXT;

	/** The outcome {@code STEP_REFERENCE} does not depend on the item names. */
	private static final Set<String> NO_ITEMS = Set.of();

	static ItemKind of(ConfigItem item) {
		return switch (item.access()) {
			case "public" -> PUBLIC;
			case "protected" -> PROTECTED;
			case "private" -> ofPrivate(item.value());
			default -> throw new IllegalArgumentException("The access of an item is public, protected or private.");
		};
	}

	private static ItemKind ofPrivate(String text) {
		if (text == null) {
			return PRIVATE_WITHOUT_TEXT;
		}
		return PlaceholderText.examine(text, NO_ITEMS) == PlaceholderText.Outcome.STEP_REFERENCE ? STEP : COMPUTED;
	}

}
