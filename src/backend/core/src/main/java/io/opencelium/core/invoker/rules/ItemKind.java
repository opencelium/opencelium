package io.opencelium.core.invoker.rules;

import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.PlaceholderText;

/**
 * The kind of an item of the config, which its access and its text decide. The rule sets of the items use it, so that
 * they tell the kinds apart in the same way.
 */
enum ItemKind {

	/** An asked item that the connector form shows to each user. */
	PUBLIC,

	/** An asked item whose value the connector form hides. */
	PROTECTED,

	/** A private item whose text has no step reference: its value is the text with the values of its placeholders. */
	COMPUTED,

	/** A private item whose text has a step reference: its value comes from the response of an authentication step. */
	STEP,

	/** A private item without a text. The kind is not known, because the text decides it. */
	PRIVATE_WITHOUT_TEXT;

	/** No item names: whether a text has a step reference does not depend on the items of the config. */
	private static final Set<String> NO_ITEMS = Set.of();

	/**
	 * @param item an item of the config of a file whose structure is correct
	 * @return the kind of the item: a private item is a step item when its text has a step reference, whether the
	 *         reference is complete or not, because the incorrect reference is an error of a step item. The decision
	 *         is the outcome of {@link PlaceholderText#examine}, which stops at the first incorrect placeholder. So a
	 *         private item whose text has an incorrect placeholder before the step reference, for example
	 *         <code>{a b}{#s.body.$.x}</code>, is a computed item and gets {@code invalid-placeholder}. After the
	 *         placeholder is repaired, it is a step item and gets {@code extra-step-item-text}.
	 */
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
