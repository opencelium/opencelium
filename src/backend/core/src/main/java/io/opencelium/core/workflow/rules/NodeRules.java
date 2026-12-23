package io.opencelium.core.workflow.rules;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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

	/** The field of a node with its name, which has no effect on an execution. */
	static final String NAME = "name";

	/** The field of a node with the URL of its request. */
	static final String URL = "url";

	/** The field of a connector operation with its connector key. */
	static final String CONNECTOR = "connector";

	private static final String CONDITION = "condition";

	private static final String ITEMS = "items";

	/** The field of a node with the media type of the body of its request. */
	static final String CONTENT_TYPE = "contentType";

	/** The field of a node with the values of its request. */
	static final String REQUEST_VALUES = "request";

	/** The field of a request with the values of the {@code :name} parts of the URL. */
	static final String PATH = "path";

	/** The field of a request with the query parameters. */
	static final String QUERY = "query";

	/** The field of a request with the headers. */
	static final String HEADER = "header";

	private static final String BODY = "body";

	private static final int NAME_MAX_LENGTH = 100;

	private static final int MIN_CONCURRENCY = 1;

	private static final int MAX_CONCURRENCY = 50;

	/** The only protocol of a request. */
	private static final String HTTP = "http";

	private static final String HTTP_START = "http://";

	private static final String HTTPS_START = "https://";

	/** The start of each reference in a text. */
	static final String REFERENCE_START = "{#";

	/** This start gives the text {@value #REFERENCE_START}, so it starts no reference. */
	static final String ESCAPED_REFERENCE_START = "{##";

	private static final char PLACEHOLDER_OPEN = '{';

	private static final char PLACEHOLDER_CLOSE = '}';

	/** The fields of the field {@code request} of a node. The values are any JSON values. */
	private static final FieldTable REQUEST = FieldTable.of(
			optional(PATH, ValueRules.object(NodeRules::examineValuesByName)),
			optional(QUERY, ValueRules.object(NodeRules::examineValuesByName)),
			optional(HEADER, ValueRules.object(NodeRules::examineValuesByName)), optional(BODY, DraftLimits::examine));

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

	/**
	 * Finds the values that can hold references: the URL, the media type of the body, the condition of an IF, the items of
	 * a LOOP and each value of a request. A field that the type of the node does not have, a value of another JSON type
	 * than its field, and an expression in place of all path parameters, query parameters or headers have an error, so the
	 * result leaves them out. The HTTP method and each name, for example of a header, are sent as they are and hold no
	 * reference.
	 *
	 * @param node the value of an alias in the nodes of a draft, which can be any JSON value
	 * @return the values, each a text or a JSON value that holds texts; none for a node without a correct type
	 */
	static Stream<JsonPart> partsWithReferences(JsonPart node) {
		return typeOf(node).stream().flatMap(type -> switch (type) {
			case OPERATION, REQUEST ->
				Stream.concat(textsAt(node, URL, CONTENT_TYPE), requestValues(node.at(REQUEST_VALUES)));
			case IF -> textsAt(node, CONDITION);
			case LOOP -> textsAt(node, ITEMS);
			case PARALLEL -> Stream.empty();
		});
	}

	/**
	 * @param nodePart a part of a node that {@link #partsWithReferences} gives
	 * @param value    the part itself, or a value in it
	 * @return {@code true} when the value is at the place of an expression: the condition of an IF, the items of a LOOP, and
	 *         in the values of a request each value with the key of an expression
	 */
	static boolean isExpression(JsonPart nodePart, JsonPart value) {
		return CONDITION.equals(nodePart.step()) || ITEMS.equals(nodePart.step())
				|| ExpressionRules.EXPRESSION.equals(value.step());
	}

	/**
	 * @param part the field of a request with its path parameters, its query parameters or its headers
	 * @return {@code true} when the part is an object with a value for each name. An expression in its place has none: only
	 *         a run would give its names.
	 */
	static boolean hasValuesByName(JsonPart part) {
		return part.isObject() && !part.has(ExpressionRules.EXPRESSION);
	}

	/**
	 * @param part a part of a node that {@link #partsWithReferences} gives
	 * @return the node, when the part is the headers of its request; empty for each other part
	 */
	static Optional<JsonPart> nodeWithHeaders(JsonPart part) {
		return HEADER.equals(part.step()) ? Optional.of(part.parent().parent()) : Optional.empty();
	}

	private static Stream<JsonPart> textsAt(JsonPart node, String... fields) {
		return Stream.of(fields).map(node::at).filter(part -> part.value() instanceof String);
	}

	private static Stream<JsonPart> requestValues(JsonPart request) {
		return Stream.concat(Stream.of(PATH, QUERY, HEADER).map(request::at).filter(NodeRules::hasValuesByName),
				Stream.of(request.at(BODY)));
	}

	/** An expression in place of the full object has only this error, and no rule examines what is in it. */
	private static void examineValuesByName(JsonPart part, Findings errors) {
		if (hasValuesByName(part)) {
			DraftLimits.examine(part, errors);
		}
		else {
			errors.add(part, CheckCode.EXPRESSION_NOT_PERMITTED);
		}
	}

	private static FieldTable fieldsOf(NodeType type) {
		FieldTable each = FieldTable.of(necessary(TYPE, ValueRules::anyText),
				optional(NAME, ValueRules.textOfAtMost(NAME_MAX_LENGTH)));
		return switch (type) {
			case OPERATION -> withRequestFields(each, necessary(URL, NodeRules::urlOfAnOperation))
				.with(necessary(CONNECTOR, ValueRules::anyText), optional("operation", ValueRules::anyText));
			case REQUEST -> withRequestFields(each, necessary(URL, NodeRules::urlOfARequest));
			case IF -> each.with(necessary(CONDITION, ValueRules::anyText));
			case LOOP -> each.with(necessary(ITEMS, ValueRules::anyText),
					optional("concurrency", NodeRules::concurrency));
			case PARALLEL -> each;
		};
	}

	/** The fields of a node that sends a request. The 2 types with these fields have different rules for the URL. */
	private static FieldTable withRequestFields(FieldTable each, Field url) {
		return each.with(necessary("method", ValueRules::anyText), url, optional("protocol", NodeRules::protocol),
				optional(CONTENT_TYPE, ValueRules::anyText),
				optional(REQUEST_VALUES, ValueRules.object(REQUEST::examine)));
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

}
