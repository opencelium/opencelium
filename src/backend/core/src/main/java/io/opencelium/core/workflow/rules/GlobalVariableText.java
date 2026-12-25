package io.opencelium.core.workflow.rules;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

/**
 * 1 text of a node with the references that {@link GlobalVariableRules} examines: those to global variables, and those
 * that read the headers of a request, because a header can hold a secret global variable. It has 1 of them or more. A
 * reference in a quoted text of an expression is only a text, so it is none of them.
 *
 * @param nodePart   the part of the node that is or holds the text, as {@link NodeRules#partsWithReferences} gives it; for
 *                   a text of a script, all inputs of the script
 * @param text       the text
 * @param references each reference of the text to a global variable, in the order of the text
 * @param headersOf  the alias of the node of each reference of the text that reads the headers of a request, in the
 *                   order of the text; always empty for a text of a stored workflow that a read examines
 */
record GlobalVariableText(JsonPart nodePart, JsonPart text, List<GlobalParam> references, List<String> headersOf) {

	GlobalVariableText {
		references = List.copyOf(references);
		headersOf = List.copyOf(headersOf);
	}

	/** Only the number of references: an alias and a text come from the body of a request. */
	@Override
	public String toString() {
		return "GlobalVariableText[references=" + references.size() + ", headersOf=" + headersOf.size() + "]";
	}

}
