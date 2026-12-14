package io.opencelium.core.invoker.rules;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.model.CheckErrorCode;

/**
 * The rules of the IDs of the operations and the authentication steps and of the items of the config:
 * <ul>
 * <li>An ID of an operation or of an authentication step has {@value #MAX_ID_LENGTH} characters or less, at least 1.
 * It starts with a letter, and has only letters, digits, {@code _} and {@code -}. A letter is an ASCII letter, because
 * an ID also names a path parameter in a URL.</li>
 * <li>The name of an item is an item name of {@link PlaceholderText#isItemName(String)}, so that a placeholder can name
 * each item.</li>
 * <li>A protected item has no default value, the text of its element. The text of a private item is no default value:
 * it gives the rule for the value of the item, so it is no error here.</li>
 * <li>A private item has no required flag, also not the flag {@code false}: the connector form does not show it.</li>
 * </ul>
 */
final class IdAndItemRules implements RuleSet {

	/** The largest number of characters in an ID. */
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

	/**
	 * @param id the text of an ID in a file
	 * @return {@code true} when the text is an ID: {@value #MAX_ID_LENGTH} characters or less and at least 1, an ASCII
	 *         letter first, and then only ASCII letters, digits, {@code _} and {@code -}
	 */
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

	/** @return {@code true} for a letter A to Z or a to z, and for no other character */
	static boolean isAsciiLetter(char character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
	}

}
