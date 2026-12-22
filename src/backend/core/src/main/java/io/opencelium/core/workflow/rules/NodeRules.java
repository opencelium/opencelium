package io.opencelium.core.workflow.rules;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.workflow.rules.FieldTable.Field;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

/**
 * The rules of the fields of 1 node. The type of a node gives its other fields, so a node without a correct type has
 * only the error of its type.
 */
final class NodeRules {

	private static final String TYPE = "type";

	private static final int NAME_MAX_LENGTH = 100;

	private static final int MIN_CONCURRENCY = 1;

	private static final int MAX_CONCURRENCY = 50;

	/** The only protocol of a request. */
	private static final String HTTP = "http";

	private static final String HTTP_START = "http://";

	private static final String HTTPS_START = "https://";

	private static final String REFERENCE_START = "{#";

	/** This start gives the text {@value #REFERENCE_START}, so it starts no reference. */
	private static final String ESCAPED_REFERENCE_START = "{##";

	private static final char PLACEHOLDER_OPEN = '{';

	private static final char PLACEHOLDER_CLOSE = '}';

	/** The fields of the field {@code request} of a node. The values are any JSON values. */
	private static final FieldTable REQUEST = FieldTable.of(
			optional("path", ValueRules.object(NodeRules::anyValue)),
			optional("query", ValueRules.object(NodeRules::anyValue)),
			optional("header", ValueRules.object(NodeRules::anyValue)), optional("body", NodeRules::anyValue));

	private static final Map<NodeType, FieldTable> FIELDS = Arrays.stream(NodeType.values())
		.collect(Collectors.toUnmodifiableMap(Function.identity(), NodeRules::fieldsOf));

	private NodeRules() {
	}

	/** @param node the value of an alias in the nodes of a draft, which can be any JSON value */
	static void examine(JsonPart node, Findings errors) {
		if (!node.isObject()) {
			errors.add(node, CheckCode.WRONG_TYPE);
			return;
		}
		JsonPart type = node.at(TYPE);
		if (!node.has(TYPE)) {
			errors.add(type, CheckCode.MISSING_FIELD);
			return;
		}
		ValueRules.text(type, errors)
			.ifPresent(text -> NodeType.of(text)
				.map(FIELDS::get)
				.ifPresentOrElse(fields -> fields.examine(node, errors),
						() -> errors.add(type, CheckCode.INVALID_VALUE)));
	}

	/** @return the type of the node; empty for a node without a correct type, which has an error */
	static Optional<NodeType> typeOf(JsonPart node) {
		return node.at(TYPE).value() instanceof String text ? NodeType.of(text) : Optional.empty();
	}

	private static FieldTable fieldsOf(NodeType type) {
		FieldTable each = FieldTable.of(necessary(TYPE, ValueRules::anyText),
				optional("name", ValueRules.textOfAtMost(NAME_MAX_LENGTH)));
		return switch (type) {
			case OPERATION -> withRequestFields(each, necessary("url", NodeRules::urlOfAnOperation))
				.with(necessary("connector", ValueRules::anyText), optional("operation", ValueRules::anyText));
			case REQUEST -> withRequestFields(each, necessary("url", NodeRules::urlOfARequest));
			case IF -> each.with(necessary("condition", ValueRules::anyText));
			case LOOP -> each.with(necessary("items", ValueRules::anyText),
					optional("concurrency", NodeRules::concurrency));
			case PARALLEL -> each;
		};
	}

	/** The fields of a node that sends a request. The 2 types with these fields have different rules for the URL. */
	private static FieldTable withRequestFields(FieldTable each, Field url) {
		return each.with(necessary("method", ValueRules::anyText), url, optional("protocol", NodeRules::protocol),
				optional("contentType", ValueRules::anyText), optional("request", ValueRules.object(REQUEST::examine)));
	}

	private static void urlOfARequest(JsonPart url, Findings errors) {
		textWith(NodeRules::startsWithAnAddress, url, errors);
	}

	/** A placeholder gives the value of an item of the connector, and only an operation node has a connector. */
	private static void urlOfAnOperation(JsonPart url, Findings errors) {
		textWith(text -> startsWithAnAddress(text) || startsWithAPlaceholder(text), url, errors);
	}

	private static void protocol(JsonPart protocol, Findings errors) {
		textWith(HTTP::equals, protocol, errors);
	}

	/** A text that has the form; a text with another form is an invalid value. */
	private static void textWith(Predicate<String> form, JsonPart value, Findings errors) {
		ValueRules.text(value, errors)
			.filter(form.negate())
			.ifPresent(_ -> errors.add(value, CheckCode.INVALID_VALUE));
	}

	/** The scheme of a URL is not case-sensitive. The rule does not read the reference, only its start. */
	private static boolean startsWithAnAddress(String url) {
		return url.regionMatches(true, 0, HTTP_START, 0, HTTP_START.length())
				|| url.regionMatches(true, 0, HTTPS_START, 0, HTTPS_START.length())
				|| url.startsWith(REFERENCE_START) && !url.startsWith(ESCAPED_REFERENCE_START);
	}

	private static boolean startsWithAPlaceholder(String url) {
		int close = url.indexOf(PLACEHOLDER_CLOSE);
		return close > 0 && url.charAt(0) == PLACEHOLDER_OPEN && PlaceholderText.isItemName(url.substring(1, close));
	}

	/** A JSON number with a fraction or an exponent is no whole number, so it has the wrong type. */
	private static void concurrency(JsonPart concurrency, Findings errors) {
		switch (concurrency.value()) {
			case Integer number when number >= MIN_CONCURRENCY && number <= MAX_CONCURRENCY -> {
			}
			case Integer _, Long _, BigInteger _ -> errors.add(concurrency, CheckCode.OUTSIDE_LIMITS);
			case null, default -> errors.add(concurrency, CheckCode.WRONG_TYPE);
		}
	}

	private static void anyValue(JsonPart value, Findings errors) {
		DraftLimits.examine(value, errors);
		ExpressionRules.examine(value, errors);
	}

}
