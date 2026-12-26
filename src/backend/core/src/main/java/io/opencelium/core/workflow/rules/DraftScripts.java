package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.stream.Stream;

import io.opencelium.common.workflow.NodeType;

/**
 * The scripts of a draft at each place that permits one. A script can be at each depth of a request, and a request can
 * have megabytes. So the search goes through the draft 1 time, and each rule uses its result.
 * <p>
 * Only {@link #inputs()} gives the inputs of a script to the rules of the references, of the expressions and of the global
 * variables, and it never gives the code: a run replaces nothing in the code. A script at a place that permits none has the
 * error of its place, so it is not here and no rule examines what is in it.
 *
 * @param nodes    the script nodes, in the order of the body
 * @param inFields the objects with the key of a script, as {@link NodeRules#scriptsInFields} gives them for each node; each
 *                 of them can break each rule of a script
 */
record DraftScripts(List<JsonPart> nodes, List<JsonPart> inFields) {

	DraftScripts {
		nodes = List.copyOf(nodes);
		inFields = List.copyOf(inFields);
	}

	/** @param draft the draft, a JSON object whose nodes can break each of their rules */
	static DraftScripts of(JsonPart draft) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return new DraftScripts(List.of(), List.of());
		}
		return new DraftScripts(
				nodes.children().filter(node -> NodeRules.typeOf(node).filter(NodeType.SCRIPT::equals).isPresent()).toList(),
				nodes.children().flatMap(NodeRules::scriptsInFields).toList());
	}

	/** @return the code of each script, which can be any JSON value; for a missing one, its place without a value */
	Stream<JsonPart> codes() {
		return withTheirFields().map(script -> script.at(ScriptRules.CODE));
	}

	/** @return the inputs of each script, each a JSON object; none for a script without inputs */
	Stream<JsonPart> inputs() {
		return withTheirFields().map(script -> script.at(ScriptRules.INPUTS)).filter(JsonPart::isObject);
	}

	/** @return for each script, the part with its code and its inputs: the script node, or the value at the key of a script */
	Stream<JsonPart> withTheirFields() {
		return Stream.concat(nodes.stream(), inFields.stream().map(script -> script.at(ScriptRules.SCRIPT)));
	}

}
