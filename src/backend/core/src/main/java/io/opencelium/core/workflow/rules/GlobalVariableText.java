package io.opencelium.core.workflow.rules;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

/**
 * 1 text of a node with its references to global variables.
 *
 * @param nodePart   the part of the node that is or holds the text, as {@link NodeRules#partsWithReferences} gives it
 * @param text       the text
 * @param references each reference of the text to a global variable, in the order of the text; 1 or more
 */
record GlobalVariableText(JsonPart nodePart, JsonPart text, List<GlobalParam> references) {

	GlobalVariableText {
		references = List.copyOf(references);
	}

}
