package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.shared.WorkflowBody;

/// Where a stop script can stand for an error of a draft, for the converter of an old template file. `steps` are the
/// names and the numbers below the node.
public record StopScriptPlace(Kind kind, String alias, List<String> steps) {

	public enum Kind {

		/// In place of the value at `steps`.
		VALUE,

		/// In a script node before the node. The value at `steps` goes.
		BEFORE_NODE,

		/// In a script node in place of the node.
		NODE

	}

	private static final int STEPS_OF_A_NODE = 3;

	private static final int STEPS_OF_THE_URL = 1;

	/// `request` and the part, for example the body.
	private static final int STEPS_OF_A_PART = 2;

	private static final int STEPS_OF_A_NAMED_VALUE = 3;

	public StopScriptPlace {
		steps = List.copyOf(steps);
	}

	/// Empty when no stop script can repair the error at `path`. `isStopScript` tells the stop scripts of the converter
	/// from its other scripts, which a stop script can replace.
	public static Optional<StopScriptPlace> of(Map<String, ?> draft, String path,
			Predicate<@Nullable Object> isStopScript) {
		List<String> steps = Findings.stepsOf(path);
		if (steps.size() < STEPS_OF_A_NODE || !WorkflowRules.NODES.equals(steps.get(1))) {
			return Optional.empty();
		}
		String alias = steps.get(STEPS_OF_A_NODE - 1);
		JsonPart node = JsonPart.of(new WorkflowBody(Map.of(WorkflowRules.DRAFT, draft)))
			.at(WorkflowRules.DRAFT)
			.at(WorkflowRules.NODES)
			.at(alias);
		return NodeRules.typeOf(node).flatMap(type -> switch (type) {
			case OPERATION, REQUEST ->
				Optional.of(inARequestNode(node, alias, steps.subList(STEPS_OF_A_NODE, steps.size()), isStopScript));
			case IF -> inTheExpression(node, alias, steps.subList(STEPS_OF_A_NODE, steps.size()), NodeRules.CONDITION,
					isStopScript);
			case LOOP -> inTheExpression(node, alias, steps.subList(STEPS_OF_A_NODE, steps.size()), NodeRules.ITEMS,
					isStopScript);
			// A script node is a stop script already, and a block must keep its steps.
			case SCRIPT, PARALLEL -> Optional.empty();
		});
	}

	/// Without the alias and the steps, which repeat texts of the file.
	@Override
	public String toString() {
		return "StopScriptPlace[kind=" + kind + "]";
	}

	/// In an IF or a LOOP, only `field` accepts a script. An error in a stop script there has no place.
	private static Optional<StopScriptPlace> inTheExpression(JsonPart node, String alias, List<String> below,
			String field, Predicate<@Nullable Object> isStopScript) {
		boolean accepts = !below.isEmpty() && below.getFirst().equals(field)
				&& !isStopScript.test(node.at(field).value());
		return accepts ? Optional.of(new StopScriptPlace(Kind.VALUE, alias, List.of(field))) : Optional.empty();
	}

	private static StopScriptPlace inARequestNode(JsonPart node, String alias, List<String> below,
			Predicate<@Nullable Object> isStopScript) {
		if (below.isEmpty() || !node.has(below.getFirst())) {
			return new StopScriptPlace(Kind.NODE, alias, List.of());
		}
		String field = below.getFirst();
		if (NodeRules.URL.equals(field)) {
			return valueOrBefore(node, alias, below, STEPS_OF_THE_URL, isStopScript);
		}
		if (NodeRules.REQUEST_VALUES.equals(field) && below.size() > 1 && node.at(field).has(below.get(1))) {
			return inTheRequest(node, alias, below, isStopScript);
		}
		return before(alias, List.of(field));
	}

	private static StopScriptPlace inTheRequest(JsonPart node, String alias, List<String> below,
			Predicate<@Nullable Object> isStopScript) {
		String part = below.get(1);
		if (NodeRules.BODY.equals(part)) {
			return valueOrBefore(node, alias, below, STEPS_OF_A_PART, isStopScript);
		}
		JsonPart values = node.at(NodeRules.REQUEST_VALUES).at(part);
		if (below.size() < STEPS_OF_A_NAMED_VALUE || !NodeRules.hasValuesByName(values)
				|| !values.has(below.get(STEPS_OF_A_PART))) {
			return before(alias, below.subList(0, STEPS_OF_A_PART));
		}
		boolean credential = NodeRules.HEADER.equals(part)
				&& RequestRules.isCredentialHeader(values.at(below.get(STEPS_OF_A_PART)));
		return credential ? before(alias, below.subList(0, STEPS_OF_A_NAMED_VALUE))
				: valueOrBefore(node, alias, below, STEPS_OF_A_NAMED_VALUE, isStopScript);
	}

	/// A value accepts a script from `outermost` steps on, but not inside an expression. When a stop script is on the
	/// path already, the error returned, so the value around that script is next.
	private static StopScriptPlace valueOrBefore(JsonPart node, String alias, List<String> below, int outermost,
			Predicate<@Nullable Object> isStopScript) {
		JsonPart part = node;
		int depth = 0;
		while (depth < below.size() && !ScriptRules.isScript(part) && !part.has(ExpressionRules.EXPRESSION)) {
			Optional<JsonPart> child = childOf(part, below.get(depth));
			if (child.isEmpty()) {
				break;
			}
			part = child.get();
			depth++;
		}
		if (isStopScript.test(part.value())) {
			depth--;
		}
		return depth >= outermost ? new StopScriptPlace(Kind.VALUE, alias, below.subList(0, depth))
				: before(alias, below.subList(0, outermost));
	}

	private static StopScriptPlace before(String alias, List<String> steps) {
		return new StopScriptPlace(Kind.BEFORE_NODE, alias, steps);
	}

	private static Optional<JsonPart> childOf(JsonPart part, String step) {
		if (part.value() instanceof List<?> list) {
			int i = Integer.parseInt(step);
			return Optional.of(new JsonPart(part, i, list.get(i)));
		}
		return part.has(step) ? Optional.of(part.at(step)) : Optional.empty();
	}

}
