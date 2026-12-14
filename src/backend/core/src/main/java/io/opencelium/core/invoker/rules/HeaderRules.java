package io.opencelium.core.invoker.rules;

import java.util.List;

import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.CheckErrorCode;

/**
 * The rule of the headers of a request, of an operation and of an authentication step: a request has no header
 * {@code Content-Type}, because the media type of its body gives that header. The name of a header is not
 * case-sensitive, so the rule applies to each case of the name, with or without a value. A response can have the
 * header, and a header whose name only holds the words, for example {@code X-Content-Type-Options}, is another
 * header.
 */
final class HeaderRules implements RuleSet {

	private static final String CONTENT_TYPE = "Content-Type";

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			// The list of an optional list element is null when the file does not give the element.
			List<Header> headers = operation.request().headers();
			for (Header header : headers == null ? List.<Header>of() : headers) {
				if (CONTENT_TYPE.equalsIgnoreCase(header.name())) {
					errors.add(header, CheckErrorCode.CONTENT_TYPE_HEADER_NOT_ALLOWED);
				}
			}
		}
	}

}
