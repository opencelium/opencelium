package io.opencelium.core.workflow.rules;

import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.reference.WorkflowReference;

final class RequestRules {

	private static final Set<String> CREDENTIAL_HEADERS = Set.of("authorization", "proxy-authorization", "cookie");

	private final boolean placeholders;

	private final CorrectExpressions expressions;

	private final Findings errors;

	private RequestRules(boolean placeholders, CorrectExpressions expressions, Findings errors) {
		this.placeholders = placeholders;
		this.expressions = expressions;
		this.errors = errors;
	}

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
			pathNames(node, parts.pathNames());
			queryNamesOfTheUrl = parts.queryNames();
		}
		else if (ScriptRules.isScript(url)) {
			pathNames(node, Set.of());
		}
		queryNames(url, queryNamesOfTheUrl, request.at(NodeRules.QUERY));
		valuesByName(request.at(NodeRules.HEADER)).forEach(this::header);
	}

	static Stream<JsonPart> valuesByName(JsonPart part) {
		return NodeRules.hasValuesByName(part) ? part.children() : Stream.empty();
	}

	private void pathNames(JsonPart node, Set<String> inUrl) {
		JsonPart request = node.at(NodeRules.REQUEST_VALUES);
		JsonPart path = request.at(NodeRules.PATH);
		if (node.has(NodeRules.REQUEST_VALUES) && !request.isObject()
				|| request.has(NodeRules.PATH) && !NodeRules.hasValuesByName(path)) {
			return;
		}
		if (inUrl.stream().anyMatch(name -> !path.has(name))) {
			errors.add(node.at(NodeRules.URL), CheckCode.URL_PARAMETER_MISMATCH);
		}
		valuesByName(path).filter(value -> !inUrl.contains(value.step()))
			.forEach(value -> errors.add(value, CheckCode.URL_PARAMETER_MISMATCH));
	}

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
		if (!isCredentialHeader(header)) {
			return;
		}
		// Only a run would show if the result of a script is a clear-text credential.
		ScriptRules.scriptsIn(header).forEach(script -> errors.add(script, CheckCode.SCRIPT_NOT_PERMITTED));
		if (isClearText(header)) {
			errors.add(header, CheckCode.CLEAR_TEXT_CREDENTIAL);
		}
	}

	static boolean isCredentialHeader(JsonPart header) {
		return CREDENTIAL_HEADERS.contains(nameOf(header));
	}

	/** Without the spaces around the name: they must not hide a header that carries a credential. */
	static String nameOf(JsonPart header) {
		return ((String) header.step()).strip().toLowerCase(Locale.ROOT);
	}

	/**
	 * Each element of a list is a value of its own: a reference in 1 element must not hide a clear text in another one.
	 */
	private boolean isClearText(JsonPart value) {
		return value.isList() ? value.elements().anyMatch(this::isClearText) : !holdsARunValue(value);
	}

	private boolean holdsARunValue(JsonPart value) {
		if (ScriptRules.isScript(value)) {
			// No clear text, because the script has an error of its own.
			return true;
		}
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
	 * Also finds a reference with a wrong form, which {@link ReferenceRules} refuses. A read of the path of each
	 * reference would need too much time here.
	 */
	static BitSet runValuesIn(String text, boolean placeholders) {
		BitSet positions = WorkflowReference.positionsIn(text);
		if (placeholders) {
			positions.or(PlaceholderText.positionsIn(text));
		}
		return positions;
	}

}
