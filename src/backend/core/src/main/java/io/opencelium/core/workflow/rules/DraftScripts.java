package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.stream.Stream;

import io.opencelium.common.workflow.NodeType;

record DraftScripts(List<JsonPart> nodes, List<JsonPart> inFields) {

	DraftScripts {
		nodes = List.copyOf(nodes);
		inFields = List.copyOf(inFields);
	}

	static DraftScripts of(JsonPart draft) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return new DraftScripts(List.of(), List.of());
		}
		return new DraftScripts(
				nodes.children().filter(node -> NodeRules.typeOf(node).filter(NodeType.SCRIPT::equals).isPresent()).toList(),
				nodes.children().flatMap(NodeRules::scriptsInFields).toList());
	}

	Stream<JsonPart> codes() {
		return withTheirFields().map(script -> script.at(ScriptRules.CODE));
	}

	Stream<JsonPart> inputs() {
		return withTheirFields().map(script -> script.at(ScriptRules.INPUTS)).filter(JsonPart::isObject);
	}

	Stream<JsonPart> withTheirFields() {
		return Stream.concat(nodes.stream(), inFields.stream().map(script -> script.at(ScriptRules.SCRIPT)));
	}

}
