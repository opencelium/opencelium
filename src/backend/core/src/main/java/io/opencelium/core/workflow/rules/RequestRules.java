package io.opencelium.core.workflow.rules;

import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * The rules of the request of a raw request and of a connector operation:
 * <ul>
 * <li>The {@code :name} parts of the URL and the names in {@code request.path} are the same.</li>
 * <li>The name of a query parameter holds no reference, and it occurs 1 time in the URL and in {@code request.query}
 * together.</li>
 * <li>The request has no clear-text credential: a username or a password in the URL, or a value of a header that
 * carries a credential, without a reference. In a connector operation a placeholder also passes, with each name. In an
 * expression, only a reference or a placeholder outside a quoted text passes, and {@link PlaceholderRules} examines the
 * name of that placeholder.</li>
 * </ul>
 * A header name is not case-sensitive. A part without its JSON type, and an expression in place of all path parameters,
 * query parameters or headers, have an error of their own, so these rules leave them out and examine the other parts.
 * <p>
 * These rules only find the place of a reference, and {@link ReferenceRules} examines its form. So a reference with a
 * wrong form is no clear-text credential, and it has the error of its form. The read of the path of a reference needs
 * much time, and a workflow of a few MB has space for hundreds of thousands of references.
 */
final class RequestRules {

	/** The headers that carry a credential, in lower case. */
	private static final Set<String> CREDENTIAL_HEADERS = Set.of("authorization", "proxy-authorization", "cookie");

	/** {@code true} for a connector operation: only a connector has items, which give a placeholder its value. */
	private final boolean placeholders;

	private final CorrectExpressions expressions;

	private final Findings errors;

	private RequestRules(boolean placeholders, CorrectExpressions expressions, Findings errors) {
		this.placeholders = placeholders;
		this.expressions = expressions;
		this.errors = errors;
	}

	/**
	 * @param draft       the draft, a JSON object whose nodes can break each of their rules
	 * @param expressions the correct expressions of the draft
	 */
	static void examine(JsonPart draft, CorrectExpressions expressions, Findings errors) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return;
		}
		nodes.children().forEach(node -> NodeRules.typeOf(node).ifPresent(type -> {
			switch (type) {
				case OPERATION -> new RequestRules(true, expressions, errors).node(node);
				case REQUEST -> new RequestRules(false, expressions, errors).node(node);
				case SCRIPT, IF, LOOP, PARALLEL -> {
				}
			}
		}));
	}

	private void node(JsonPart node) {
		if (errors.isFull()) {
			return;
		}
		JsonPart url = node.at(NodeRules.URL);
		JsonPart request = node.at(NodeRules.REQUEST_VALUES);
		List<String> queryNamesOfTheUrl = List.of();
		if (url.value() instanceof String text) {
			NodeUrl parts = new NodeUrl(text, runValuesIn(text));
			if (parts.hasClearTextCredential()) {
				errors.add(url, CheckCode.CLEAR_TEXT_CREDENTIAL);
			}
			JsonPart path = request.at(NodeRules.PATH);
			// Only a run would give the names of an expression, so the rules compare none of them with the URL.
			if (isMissingOrAnObject(node, NodeRules.REQUEST_VALUES) && isMissingOrAnObject(request, NodeRules.PATH)
					&& !path.has(ExpressionRules.EXPRESSION)) {
				pathNames(url, parts.pathNames(), path);
			}
			queryNamesOfTheUrl = parts.queryNames();
		}
		queryNames(url, queryNamesOfTheUrl, request.at(NodeRules.QUERY));
		valuesByName(request.at(NodeRules.HEADER)).forEach(this::header);
	}

	/** A missing field holds no name. The names in a field with another JSON type than an object are not known. */
	private static boolean isMissingOrAnObject(JsonPart object, String field) {
		return !object.has(field) || object.at(field).isObject();
	}

	/** @return the values of a part of the request; none for a missing part, for no object and for an expression */
	static Stream<JsonPart> valuesByName(JsonPart part) {
		return NodeRules.hasValuesByName(part) ? part.children() : Stream.empty();
	}

	/** The URL has 1 error for all its names, because the JSON Pointer of the error names no part of the URL. */
	private void pathNames(JsonPart url, Set<String> inUrl, JsonPart path) {
		if (inUrl.stream().anyMatch(name -> !path.has(name))) {
			errors.add(url, CheckCode.URL_PARAMETER_MISMATCH);
		}
		valuesByName(path).filter(value -> !inUrl.contains(value.step()))
			.forEach(value -> errors.add(value, CheckCode.URL_PARAMETER_MISMATCH));
	}

	/**
	 * A name of the URL that {@code request.query} also has gets its error there. The URL has the error only for a name
	 * that it alone repeats.
	 */
	private void queryNames(JsonPart url, List<String> inUrl, JsonPart query) {
		Set<String> names = new HashSet<>();
		boolean referenceInUrl = false;
		boolean repeatedInUrl = false;
		for (String name : inUrl) {
			if (holdsAReference(name)) {
				referenceInUrl = true;
			}
			else if (!names.add(name) && !query.has(name)) {
				repeatedInUrl = true;
			}
		}
		if (referenceInUrl) {
			errors.add(url, CheckCode.QUERY_NAME_REFERENCE);
		}
		if (repeatedInUrl) {
			errors.add(url, CheckCode.QUERY_NAME_REPEATED);
		}
		valuesByName(query).forEach(value -> {
			String name = (String) value.step();
			if (holdsAReference(name)) {
				errors.add(value, CheckCode.QUERY_NAME_REFERENCE);
			}
			else if (names.contains(name)) {
				errors.add(value, CheckCode.QUERY_NAME_REPEATED);
			}
		});
	}

	private void header(JsonPart header) {
		if (isCredentialHeader(header) && isClearText(header)) {
			errors.add(header, CheckCode.CLEAR_TEXT_CREDENTIAL);
		}
	}

	/**
	 * @param header the part at the name of a header
	 * @return {@code true} for a header that carries a credential; a header name is not case-sensitive
	 */
	static boolean isCredentialHeader(JsonPart header) {
		return CREDENTIAL_HEADERS.contains(nameOf(header));
	}

	/**
	 * @param header the part at the name of a header
	 * @return the name in lower case. Spaces around a name must not hide a credential, so the name has none of them.
	 */
	static String nameOf(JsonPart header) {
		return ((String) header.step()).strip().toLowerCase(Locale.ROOT);
	}

	/**
	 * Each element of a list is a value of its own, so 1 reference does not cover the other elements. Another value,
	 * also an object with an expression, is 1 value with all texts in it. The levels of the draft are in their limit, so
	 * the recursion has a limit too.
	 */
	private boolean isClearText(JsonPart value) {
		return value.isList() ? value.elements().anyMatch(this::isClearText) : !holdsARunValue(value);
	}

	private boolean holdsARunValue(JsonPart value) {
		if (ExpressionRules.EXPRESSION.equals(value.step())) {
			return expressions.holdsARunValue(value, placeholders);
		}
		return value.value() instanceof String text ? !runValuesIn(text).isEmpty()
				: value.children().anyMatch(this::holdsARunValue);
	}

	private static boolean holdsAReference(String name) {
		return !WorkflowReference.positionsIn(name).isEmpty();
	}

	private BitSet runValuesIn(String text) {
		return runValuesIn(text, placeholders);
	}

	/**
	 * @param placeholders {@code true} for a text of a connector operation, in which a placeholder has a value
	 * @return the index of each character of a text whose value only a run gives
	 */
	static BitSet runValuesIn(String text, boolean placeholders) {
		BitSet positions = WorkflowReference.positionsIn(text);
		if (placeholders) {
			positions.or(PlaceholderText.positionsIn(text));
		}
		return positions;
	}

}
