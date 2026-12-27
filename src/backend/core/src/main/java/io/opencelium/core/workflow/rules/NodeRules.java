package io.opencelium.core.workflow.rules;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.common.workflow.OnError;
import io.opencelium.core.workflow.rules.FieldTable.Field;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

/**
 * The rules of the fields of 1 node. The type of a node gives its other fields, so a node without a correct type has
 * only the error of its type. These rules also know the places of a node that can hold a reference or a script, and
 * {@link ScriptRules} has the rules of a script at such a place.
 */
final class NodeRules {

	private static final String TYPE = "type";

	/** The field of a node with its name, which has no effect on an execution. */
	static final String NAME = "name";

	/** The field of a node with the URL of its request. */
	static final String URL = "url";

	/** The field of a connector operation with its connector key. */
	static final String CONNECTOR = "connector";

	/** The field with the ID of the operation of the invoker from which a connector operation comes. */
	static final String OPERATION = "operation";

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

	/** The fields of the field {@code request} of a node. The values are any JSON values, also with scripts in them. */
	private static final FieldTable REQUEST = FieldTable.of(
			optional(PATH, ValueRules.object(NodeRules::examineValuesByName)),
			optional(QUERY, ValueRules.object(NodeRules::examineValuesByName)),
			optional(HEADER, ValueRules.object(NodeRules::examineValuesByName)),
			optional(BODY, DraftLimits::examineOutsideScripts));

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
	 * a LOOP, and each value of a request. A script can also hold references, in its inputs, and {@link DraftScripts#inputs}
	 * gives these. A field that the type of the node does not have, a value of another JSON type than its field, and an
	 * expression in place of all path parameters, query parameters or headers have an error, so the result leaves them out.
	 * The HTTP method and each name, for example of a header, are sent as they are and hold no reference.
	 *
	 * @param node the value of an alias in the nodes of a draft, which can be any JSON value
	 * @return the values, each a text or a JSON value that holds texts; none for a node without a correct type. No value
	 *         is a script, but a value of a request can hold one. {@link ScriptRules#childrenOutsideScripts} leaves it out.
	 */
	static Stream<JsonPart> partsWithReferences(JsonPart node) {
		return typeOf(node).stream().flatMap(type -> switch (type) {
			case OPERATION, REQUEST ->
				Stream.concat(textsAt(node, URL, CONTENT_TYPE), requestValues(node.at(REQUEST_VALUES)));
			case IF -> textsAt(node, CONDITION);
			case LOOP -> textsAt(node, ITEMS);
			case SCRIPT, PARALLEL -> Stream.empty();
		});
	}

	/**
	 * Finds the scripts that give the value of a field, at each place that permits one: the full URL, the condition of an
	 * IF, the items of a LOOP, the full body, and at each depth in the body, in a path parameter, in a query parameter and
	 * in a header. A script at another place has the error of its place, so the result leaves it out: in place of all path
	 * parameters, query parameters or headers, in a header that carries a credential, and in an input of a script.
	 *
	 * @param node the value of an alias in the nodes of a draft, which can be any JSON value
	 * @return the objects with the key of a script, which can break each rule of a script; none for a script node
	 */
	static Stream<JsonPart> scriptsInFields(JsonPart node) {
		return typeOf(node).stream().flatMap(type -> switch (type) {
			case OPERATION, REQUEST -> Stream.concat(scriptAt(node, URL), scriptsInRequest(node.at(REQUEST_VALUES)));
			case IF -> scriptAt(node, CONDITION);
			case LOOP -> scriptAt(node, ITEMS);
			case SCRIPT, PARALLEL -> Stream.empty();
		});
	}

	/**
	 * @param nodePart a part of a node that {@link #partsWithReferences} gives, or the inputs of a script
	 * @param value    the part itself, or a value in it
	 * @return {@code true} when the value is at the place of an expression: the text of the condition of an IF and of the
	 *         items of a LOOP, and in the values of a request and in the inputs of a script each value with the key of an
	 *         expression
	 */
	static boolean isExpression(JsonPart nodePart, JsonPart value) {
		return CONDITION.equals(nodePart.step()) || ITEMS.equals(nodePart.step())
				|| ExpressionRules.EXPRESSION.equals(value.step());
	}

	/**
	 * @param part the field of a request with its path parameters, its query parameters or its headers
	 * @return {@code true} when the part is an object with a value for each name. An expression and a script in its place
	 *         have none: only a run would give their names.
	 */
	static boolean hasValuesByName(JsonPart part) {
		return part.isObject() && !part.has(ExpressionRules.EXPRESSION) && !ScriptRules.isScript(part);
	}

	/**
	 * @param part a part of a node that {@link #partsWithReferences} gives, or the inputs of a script
	 * @return the node, when the part is the headers of its request; empty for each other part, also for the inputs of a
	 *         script that gives the value of a header
	 */
	static Optional<JsonPart> nodeWithHeaders(JsonPart part) {
		return HEADER.equals(part.step()) ? Optional.of(part.parent().parent()) : Optional.empty();
	}

	private static Stream<JsonPart> textsAt(JsonPart node, String... fields) {
		return Stream.of(fields).map(node::at).filter(part -> part.value() instanceof String);
	}

	private static Stream<JsonPart> requestValues(JsonPart request) {
		return Stream.concat(Stream.of(PATH, QUERY, HEADER).map(request::at).filter(NodeRules::hasValuesByName),
				Stream.of(request.at(BODY)).filter(body -> !ScriptRules.isScript(body)));
	}

	private static Stream<JsonPart> scriptAt(JsonPart node, String field) {
		return Stream.of(node.at(field)).filter(ScriptRules::isScript);
	}

	/** {@link RequestRules} refuses each script in a header that carries a credential. */
	private static Stream<JsonPart> scriptsInRequest(JsonPart request) {
		Stream<JsonPart> parameters = Stream.of(PATH, QUERY).map(request::at).flatMap(RequestRules::valuesByName);
		Stream<JsonPart> headers = RequestRules.valuesByName(request.at(HEADER))
			.filter(header -> !RequestRules.isCredentialHeader(header));
		return Stream.of(parameters, headers, Stream.of(request.at(BODY)))
			.flatMap(Function.identity())
			.flatMap(value -> ScriptRules.scriptsIn(value).stream());
	}

	/**
	 * A script or an expression in place of the full object has only this error, and no rule examines what is in it. An
	 * object with the keys of both is a script.
	 */
	private static void examineValuesByName(JsonPart part, Findings errors) {
		if (hasValuesByName(part)) {
			DraftLimits.examineOutsideScripts(part, errors);
		}
		else {
			errors.add(part, ScriptRules.isScript(part) ? CheckCode.SCRIPT_NOT_PERMITTED
					: CheckCode.EXPRESSION_NOT_PERMITTED);
		}
	}

	/**
	 * @param rule the rule of the text of a field
	 * @return the rule of a field that also permits a script. {@link ScriptRules} examines the script. The rule of the text
	 *         does not apply to it, because only a run gives the text.
	 */
	private static BiConsumer<JsonPart, Findings> orScript(BiConsumer<JsonPart, Findings> rule) {
		return (value, errors) -> {
			if (!ScriptRules.isScript(value)) {
				rule.accept(value, errors);
			}
		};
	}

	private static FieldTable fieldsOf(NodeType type) {
		FieldTable each = FieldTable.of(necessary(TYPE, ValueRules::anyText),
				optional(NAME, ValueRules.textOfAtMost(NAME_MAX_LENGTH)));
		return switch (type) {
			case OPERATION ->
				withRequestFields(each, necessary(URL, orScript(ValueRules.textWith(NodeRules::startsAsUrlOfAnOperation))))
					.with(necessary(CONNECTOR, ValueRules::anyText), optional(OPERATION, ValueRules::anyText));
			case REQUEST ->
				withRequestFields(each, necessary(URL, orScript(ValueRules.textWith(NodeRules::startsWithAnAddress))));
			case SCRIPT -> ScriptRules.withFields(each);
			case IF -> each.with(necessary(CONDITION, orScript(ValueRules::anyText)));
			case LOOP -> each.with(necessary(ITEMS, orScript(ValueRules::anyText)),
					optional("concurrency", ValueRules.wholeNumber(MIN_CONCURRENCY, MAX_CONCURRENCY)));
			case PARALLEL -> each;
		};
	}

	/** The fields of a node that sends a request. The 2 types with these fields have different rules for the URL. */
	private static FieldTable withRequestFields(FieldTable each, Field url) {
		return each.with(necessary("method", ValueRules::anyText), url,
				optional("protocol", ValueRules.textWith(HTTP::equals)), optional(CONTENT_TYPE, ValueRules::anyText),
				optional(REQUEST_VALUES, ValueRules.object(REQUEST::examine)),
				optional("onError", ValueRules.textWith(text -> OnError.of(text).isPresent())));
	}

	/** A placeholder gives the value of an item of the connector, and only an operation node has a connector. */
	private static boolean startsAsUrlOfAnOperation(String url) {
		return startsWithAnAddress(url) || startsWithAPlaceholder(url);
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

}
