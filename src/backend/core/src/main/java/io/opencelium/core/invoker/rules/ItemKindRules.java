package io.opencelium.core.invoker.rules;

import java.util.HashSet;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.StepReference;

final class ItemKindRules implements RuleSet {

	private static final String ENCODE = "encode";

	private static final String LIFETIME = "lifetime";

	private static final int MIN_LIFETIME = 1;

	/** Without item names, the outcome is {@code CORRECT} only for a text without a placeholder. */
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

	private static void placeholders(ConfigItem item, Set<String> itemNames, RuleErrors errors) {
		PlaceholderText.Outcome outcome = PlaceholderText.examine(item.value(), itemNames);
		if (outcome == PlaceholderText.Outcome.INCORRECT_PLACEHOLDER) {
			errors.add(item, CheckErrorCode.INVALID_PLACEHOLDER);
		}
		else if (outcome == PlaceholderText.Outcome.UNKNOWN_ITEM) {
			errors.add(item, CheckErrorCode.UNKNOWN_ITEM);
		}
	}

	private static boolean isCorrectLifetime(ConfigItem item) {
		if (item.lifetime() instanceof Integer seconds) {
			return seconds >= MIN_LIFETIME;
		}
		return item.lifetime() instanceof String text && isReferenceToStepOf(item.value(), text);
	}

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
