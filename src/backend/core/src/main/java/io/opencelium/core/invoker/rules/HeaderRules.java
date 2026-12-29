package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.request.RequestHeaders;

final class HeaderRules implements RuleSet {

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String NAME = "name";

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			List<Header> headers = operation.request().headers();
			for (Header header : headers == null ? List.<Header>of() : headers) {
				examine(header, errors);
			}
		}
	}

	private static void examine(Header header, RuleErrors errors) {
		if (CONTENT_TYPE.equalsIgnoreCase(header.name())) {
			errors.add(header, CheckErrorCode.CONTENT_TYPE_HEADER_NOT_ALLOWED);
		}
		if (!RequestHeaders.isToken(header.name())) {
			errors.add(header, NAME, CheckErrorCode.INVALID_HEADER_NAME);
		}
		if (header.value() != null && hasIncorrectText(header.value())) {
			errors.add(header, CheckErrorCode.INVALID_HEADER_VALUE);
		}
	}

	/**
	 * Only the text around the placeholders: the value of an item is not known here, so the request client examines the
	 * full value again before it sends a request.
	 */
	private static boolean hasIncorrectText(String value) {
		return switch (PlaceholderText.examine(value, Set.of())) {
			case CORRECT, UNKNOWN_ITEM ->
				!RequestHeaders.isValue(PlaceholderText.replacePlaceholders(value, itemName -> ""));
			case INCORRECT_PLACEHOLDER, STEP_REFERENCE -> false;
		};
	}

}
