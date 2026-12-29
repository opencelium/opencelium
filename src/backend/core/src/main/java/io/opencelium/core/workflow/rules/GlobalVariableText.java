package io.opencelium.core.workflow.rules;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

record GlobalVariableText(JsonPart nodePart, JsonPart text, List<GlobalParam> references, List<String> headersOf) {

	GlobalVariableText {
		references = List.copyOf(references);
		headersOf = List.copyOf(headersOf);
	}

	/** Without the text and the aliases: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableText[references=" + references.size() + ", headersOf=" + headersOf.size() + "]";
	}

}
