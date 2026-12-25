package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.request.RequestHeaders;

/**
 * The rules of the headers of a request, of an operation and of an authentication step. They refuse a header that no
 * request can have, so that the file has the error and not each request of a workflow:
 * <ul>
 * <li>A request has no header {@code Content-Type}, because the media type of its body gives that header. The name of a
 * header is not case-sensitive, so the rule applies to each case of the name, with or without a value. A header whose
 * name only holds the words, for example {@code X-Content-Type-Options}, is another header.</li>
 * <li>The name is a token of HTTP, also for a header without a value, which gets its value from a workflow.</li>
 * <li>The text of the value around its placeholders has only characters that a header can have. A line break around the
 * text is a part of the value. The value of an item can come from the connector, from an authentication step or from the
 * text of another item, so the send examines it.</li>
 * </ul>
 * {@link RequestHeaders} defines the characters, as for the send of a request. A text with an incorrect placeholder or
 * with a step reference has only the error of {@link PlaceholderAndUrlRules}, because the end of the text around it is
 * not certain. The headers of a response have no rule: they describe what the external system sends.
 */
final class HeaderRules implements RuleSet {

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String NAME = "name";

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			// The list of an optional list element is null when the file does not give the element.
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

	/** @return {@code true} when the text around the correct placeholders has a character that no header can have */
	private static boolean hasIncorrectText(String value) {
		return switch (PlaceholderText.examine(value, Set.of())) {
			case CORRECT, UNKNOWN_ITEM ->
				!RequestHeaders.isValue(PlaceholderText.replacePlaceholders(value, itemName -> ""));
			case INCORRECT_PLACEHOLDER, STEP_REFERENCE -> false;
		};
	}

}
