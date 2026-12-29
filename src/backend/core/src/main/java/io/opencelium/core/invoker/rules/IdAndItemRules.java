package io.opencelium.core.invoker.rules;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.model.CheckErrorCode;

final class IdAndItemRules implements RuleSet {

	static final int MAX_ID_LENGTH = 100;

	private static final String PROTECTED = "protected";

	private static final String PRIVATE = "private";

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (ConfigItem item : invoker.config()) {
			examine(item, errors);
		}
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			if (!isId(operation.id())) {
				errors.add(operation, "id", CheckErrorCode.INVALID_ID);
			}
		}
	}

	static boolean isId(String id) {
		if (id.isEmpty() || id.length() > MAX_ID_LENGTH || !isAsciiLetter(id.charAt(0))) {
			return false;
		}
		for (int i = 1; i < id.length(); i++) {
			char character = id.charAt(i);
			if (!isAsciiLetter(character) && !(character >= '0' && character <= '9') && character != '_'
					&& character != '-') {
				return false;
			}
		}
		return true;
	}

	private static void examine(ConfigItem item, RuleErrors errors) {
		if (!PlaceholderText.isItemName(item.name())) {
			errors.add(item, "name", CheckErrorCode.INVALID_ITEM_NAME);
		}
		if (PRIVATE.equals(item.access()) && item.required() != null) {
			errors.add(item, "required", CheckErrorCode.ITEM_REQUIRED_NOT_ALLOWED);
		}
		if (PROTECTED.equals(item.access()) && item.value() != null) {
			errors.add(item, CheckErrorCode.ITEM_VALUE_NOT_ALLOWED);
		}
	}

	static boolean isAsciiLetter(char character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
	}

}
