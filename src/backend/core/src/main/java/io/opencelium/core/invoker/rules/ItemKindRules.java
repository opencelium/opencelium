package io.opencelium.core.invoker.rules;

import java.util.HashSet;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.StepReference;

/**
 * The rules that an item has by its {@link ItemKind}: its text, its attribute {@code encode} and its attribute
 * {@code lifetime}.
 * <ul>
 * <li>A private item always has a text, which gives the rule for its value. A private item without a text has the
 * error {@link CheckErrorCode#MISSING_ITEM_TEXT} and no other error of this rule set, because the text decides its
 * kind.</li>
 * <li>The default value of a public item has no placeholder and no step reference: the value of a public item comes
 * from the connector form. A backslash before an opening brace gives the brace as a character, so it is no
 * placeholder. The error is {@link CheckErrorCode#ITEM_REFERENCE_NOT_ALLOWED}, also for an incorrect placeholder, and
 * a protected item has no default value at all, so it has no error of this rule.</li>
 * <li>A placeholder in the text of a computed item is correct and names an item of the config, which can come after
 * the computed item in the file.</li>
 * <li>Only a computed item has {@code encode}.</li>
 * <li>Only a step item has {@code lifetime}. It is a whole number of seconds from 1, or a step reference to the
 * authentication step of the text of the item. Another lifetime has 1 error, whatever is wrong with it, for example a
 * reference to another step or to a step that the file does not have. When the text of the item is no correct step
 * reference, the text has its own error, and a lifetime that is a correct step reference gets no error.</li>
 * </ul>
 * The error of an attribute is at the attribute, and the error of a text is at the item. The text of a step item is
 * examined by {@link StepReferenceRules}. A text can be megabytes long, so the rule set reads each text a constant
 * number of times, from left to right, with {@link PlaceholderText#examine}, which builds no list and throws no
 * exception.
 */
final class ItemKindRules implements RuleSet {

	private static final String ENCODE = "encode";

	private static final String LIFETIME = "lifetime";

	/** The smallest number of seconds that a lifetime can have. */
	private static final int MIN_LIFETIME = 1;

	/** No item: a text has the outcome {@code CORRECT} without items exactly when it has no placeholder. */
	private static final Set<String> NO_ITEMS = Set.of();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		Set<String> itemNames = new HashSet<>();
		for (ConfigItem item : invoker.config()) {
			itemNames.add(item.name());
		}
		for (ConfigItem item : invoker.config()) {
			examine(item, itemNames, errors);
		}
	}

	private static void examine(ConfigItem item, Set<String> itemNames, RuleErrors errors) {
		ItemKind kind = ItemKind.of(item);
		if (kind == ItemKind.PRIVATE_WITHOUT_TEXT) {
			errors.add(item, CheckErrorCode.MISSING_ITEM_TEXT);
			return;
		}
		if (kind == ItemKind.PUBLIC && item.value() != null
				&& PlaceholderText.examine(item.value(), NO_ITEMS) != PlaceholderText.Outcome.CORRECT) {
			errors.add(item, CheckErrorCode.ITEM_REFERENCE_NOT_ALLOWED);
		}
		if (kind == ItemKind.COMPUTED) {
			placeholders(item, itemNames, errors);
		}
		if (item.encode() != null && kind != ItemKind.COMPUTED) {
			errors.add(item, ENCODE, CheckErrorCode.ENCODE_NOT_ALLOWED);
		}
		if (item.lifetime() != null) {
			if (kind != ItemKind.STEP) {
				errors.add(item, LIFETIME, CheckErrorCode.LIFETIME_NOT_ALLOWED);
			}
			else if (!isCorrectLifetime(item)) {
				errors.add(item, LIFETIME, CheckErrorCode.INVALID_LIFETIME);
			}
		}
	}

	/** The text of a computed item has no step reference, so only the placeholders can be wrong. */
	private static void placeholders(ConfigItem item, Set<String> itemNames, RuleErrors errors) {
		PlaceholderText.Outcome outcome = PlaceholderText.examine(item.value(), itemNames);
		if (outcome == PlaceholderText.Outcome.INCORRECT_PLACEHOLDER) {
			errors.add(item, CheckErrorCode.INVALID_PLACEHOLDER);
		}
		else if (outcome == PlaceholderText.Outcome.UNKNOWN_ITEM) {
			errors.add(item, CheckErrorCode.UNKNOWN_ITEM);
		}
	}

	/** @param item a step item with a lifetime: a {@link Integer} when the file has a whole number, else a text */
	private static boolean isCorrectLifetime(ConfigItem item) {
		if (item.lifetime() instanceof Integer seconds) {
			return seconds >= MIN_LIFETIME;
		}
		return item.lifetime() instanceof String text && isReferenceToStepOf(item.value(), text);
	}

	/**
	 * @param itemText     the text of the step item
	 * @param lifetimeText the lifetime of the item, a text that is not a whole number
	 * @return {@code true} when the lifetime is a correct step reference to the step of the text of the item, or when
	 *         it is a correct step reference and the text of the item names no step, because that error is at the text
	 */
	private static boolean isReferenceToStepOf(String itemText, String lifetimeText) {
		if (!(StepReference.read(lifetimeText) instanceof StepReference.Found lifetime)) {
			return false;
		}
		if (!(StepReference.read(itemText) instanceof StepReference.Found own)) {
			return true;
		}
		return lifetime.reference().stepId().equals(own.reference().stepId());
	}

}
