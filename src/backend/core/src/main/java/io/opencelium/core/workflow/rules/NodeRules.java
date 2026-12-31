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

/** The database keeps these field names in each workflow, and the engine reads them with constants of its own. */
final class NodeRules {

	private static final String TYPE = "type";

	static final String NAME = "name";

	static final String URL = "url";

	static final String CONNECTOR = "connector";

	static final String OPERATION = "operation";

	private static final String CONDITION = "condition";

	private static final String ITEMS = "items";

	static final String METHOD = "method";

	static final String CONTENT_TYPE = "contentType";

	static final String REQUEST_VALUES = "request";

	static final String PATH = "path";

	static final String QUERY = "query";

	static final String HEADER = "header";

	static final String BODY = "body";

	static final String RETRY = "retry";

	static final String SPLIT = "split";

	private static final int NAME_MAX_LENGTH = 100;

	private static final int MIN_CONCURRENCY = 1;

	private static final int MAX_CONCURRENCY = 50;

	private static final int MIN_TIMEOUT_SECONDS = 1;

	private static final int MAX_TIMEOUT_SECONDS = 300;

	private static final String HTTP = "http";

	private static final String HTTP_START = "http://";

	private static final String HTTPS_START = "https://";

	static final String REFERENCE_START = "{#";

	static final String ESCAPED_REFERENCE_START = "{##";

	private static final char PLACEHOLDER_OPEN = '{';

	private static final char PLACEHOLDER_CLOSE = '}';

	private static final FieldTable REQUEST = FieldTable.of(
			optional(PATH, ValueRules.object(NodeRules::examineValuesByName)),
			optional(QUERY, ValueRules.object(NodeRules::examineValuesByName)),
			optional(HEADER, ValueRules.object(NodeRules::examineValuesByName)),
			optional(BODY, DraftLimits::examineOutsideScripts));

	private static final Map<NodeType, FieldTable> FIELDS = Arrays.stream(NodeType.values())
		.collect(Collectors.toUnmodifiableMap(Function.identity(), NodeRules::fieldsOf));

	private NodeRules() {
	}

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

	static Optional<NodeType> typeOf(JsonPart node) {
		return node.at(TYPE).value() instanceof String text ? NodeType.of(text) : Optional.empty();
	}

	static boolean isDivided(JsonPart node) {
		return node.has(SPLIT) && typeOf(node).map(type -> switch (type) {
			case OPERATION, REQUEST -> true;
			case SCRIPT, IF, LOOP, PARALLEL -> false;
		}).orElse(false);
	}

	/**
	 * Gives no input of a script: a caller must also go through {@link DraftScripts#inputs}. A value of a request can
	 * hold a script at each depth, and the caller must leave it out, as {@link ScriptRules#childrenOutsideScripts}
	 * does: a run replaces nothing in its code.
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

	static Stream<JsonPart> scriptsInFields(JsonPart node) {
		return typeOf(node).stream().flatMap(type -> switch (type) {
			case OPERATION, REQUEST -> Stream.concat(scriptAt(node, URL), scriptsInRequest(node.at(REQUEST_VALUES)));
			case IF -> scriptAt(node, CONDITION);
			case LOOP -> scriptAt(node, ITEMS);
			case SCRIPT, PARALLEL -> Stream.empty();
		});
	}

	static boolean isExpression(JsonPart nodePart, JsonPart value) {
		return CONDITION.equals(nodePart.step()) || ITEMS.equals(nodePart.step())
				|| ExpressionRules.EXPRESSION.equals(value.step());
	}

	static boolean hasValuesByName(JsonPart part) {
		return part.isObject() && !part.has(ExpressionRules.EXPRESSION) && !ScriptRules.isScript(part);
	}

	/**
	 * Only for a part that {@link #partsWithReferences} gives or for all inputs of a script: a key of a body can have
	 * the name of the headers too. The inputs of a script in a header are no headers, because a script gets no secret.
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

	private static Stream<JsonPart> scriptsInRequest(JsonPart request) {
		Stream<JsonPart> parameters = Stream.of(PATH, QUERY).map(request::at).flatMap(RequestRules::valuesByName);
		Stream<JsonPart> headers = RequestRules.valuesByName(request.at(HEADER))
			.filter(header -> !RequestRules.isCredentialHeader(header));
		return Stream.of(parameters, headers, Stream.of(request.at(BODY)))
			.flatMap(Function.identity())
			.flatMap(value -> ScriptRules.scriptsIn(value).stream());
	}

	private static void examineValuesByName(JsonPart part, Findings errors) {
		if (hasValuesByName(part)) {
			DraftLimits.examineOutsideScripts(part, errors);
		}
		else {
			errors.add(part, ScriptRules.isScript(part) ? CheckCode.SCRIPT_NOT_PERMITTED
					: CheckCode.EXPRESSION_NOT_PERMITTED);
		}
	}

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

	private static FieldTable withRequestFields(FieldTable each, Field url) {
		return each.with(necessary(METHOD, ValueRules::anyText), url,
				optional("protocol", ValueRules.textWith(HTTP::equals)), optional(CONTENT_TYPE, ValueRules::anyText),
				optional(REQUEST_VALUES, ValueRules.object(REQUEST::examine)),
				optional("timeoutSeconds", ValueRules.wholeNumber(MIN_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS)),
				optional(RETRY, RetryRules::examine), optional(SPLIT, SplitRules::examine),
				optional("onError", ValueRules.textWith(text -> OnError.of(text).isPresent())));
	}

	private static boolean startsAsUrlOfAnOperation(String url) {
		return startsWithAnAddress(url) || startsWithAPlaceholder(url);
	}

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
