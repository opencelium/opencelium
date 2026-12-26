package io.opencelium.execution.node;

import java.util.LinkedHashMap;
import java.util.Map;

import io.opencelium.execution.ocel.PreparationResult.Prepared;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.script.ScriptForm;

/**
 * Makes a node that the preparation can read from a node that has a script, or a reference or an expression with an
 * incorrect form. A correct reference takes the place of each such value. Only a run gives the value of a reference, so
 * the preparation does not examine its field, and it finds the errors of the other fields. The result is only for an
 * examination: it is not the node of the workflow, so nobody executes it.
 */
final class ReadableNode {

	/** A reference to the start data. Each field that accepts a text accepts it. */
	private static final String REFERENCE = "{#webhook.body}";

	/** The text that gives the 2 characters of {@link OpenValueReader#REFERENCE_START} and starts no reference. */
	private static final String ESCAPED_REFERENCE_START = "{##";

	private ReadableNode() {
	}

	/** @return the same data with a node without a script, whose references and expressions all have a correct form */
	@SuppressWarnings("unchecked")
	static NodeInput of(NodeInput input) {
		Map<String, ?> node = (Map<String, ?>) JsonCopy.of(input.node(), ReadableNode::readable);
		return new NodeInput(input.alias(), input.path(), node, input.limits(), input.calculationLimits(),
				input.maxPages(), input.secretVariables(), input.connector());
	}

	private static Object readable(Object value) {
		return switch (value) {
			case String text when text.contains(OpenValueReader.REFERENCE_START) -> readableText(text);
			case Map<?, ?> object when ScriptForm.isScript(object) -> REFERENCE;
			// The copy of a correct expression is a new object, so nobody reads its text as a text with references.
			case Map<?, ?> object when object.get(OpenValueReader.EXPRESSION) instanceof String expression ->
				PreparedExpression.prepare(expression) instanceof Prepared ? new LinkedHashMap<>(object) : REFERENCE;
			case null, default -> value;
		};
	}

	/**
	 * A text without an incorrect reference stays as it is, so its correct references keep their own errors. In another
	 * text, each other character stays, because the {@code :name} parts of a URL can be between its references.
	 */
	private static String readableText(String text) {
		StringBuilder readable = new StringBuilder();
		boolean incorrect = false;
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			incorrect |= part instanceof WorkflowReference.Incorrect;
			readable.append(switch (part) {
				case WorkflowReference.Text(String characters) ->
					characters.replace(OpenValueReader.REFERENCE_START, ESCAPED_REFERENCE_START);
				case WorkflowReference.Found _, WorkflowReference.Incorrect _ -> REFERENCE;
			});
		}
		return incorrect ? readable.toString() : text;
	}

}
