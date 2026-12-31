package io.opencelium.execution.node;

import java.util.LinkedHashMap;
import java.util.Map;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.ocel.Expression;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.script.ScriptForm;

/** Only for an examination: the result is not the node of the workflow, so nobody may execute it. */
final class ReadableNode {

	private static final String REFERENCE = "{#webhook.body}";

	private static final String ESCAPED_REFERENCE_START = "{##";

	private static final String EMPTY_TEXT = "''";

	/** The node then has other references than the workflow, so no examination can tell their source lists. */
	private boolean hidAReference;

	private ReadableNode() {
	}

	@SuppressWarnings("unchecked")
	static NodeInput of(NodeInput input) {
		ReadableNode readable = new ReadableNode();
		Map<String, ?> node = (Map<String, ?>) JsonCopy.of(input.node(), readable::readable);
		return new NodeInput(input.alias(), input.path(), node, input.limits(), input.calculationLimits(),
				input.maxPages(), input.secretVariables(), input.connector(), input.timeLimit(), input.retry(),
				input.split(), readable.hidAReference ? null : input.sourceLists());
	}

	private Object readable(Object value) {
		return switch (value) {
			case String text when text.contains(OpenValueReader.REFERENCE_START) -> readableText(text);
			case Map<?, ?> object when ScriptForm.isScript(object) -> hidden();
			case Map<?, ?> object when object.get(OpenValueReader.EXPRESSION) instanceof String expression ->
				switch (ExpressionReader.read(expression)) {
					case ExpressionResult.Correct(Expression tree) -> readableExpression(object, expression, tree);
					case ExpressionResult.Incorrect _ -> hidden();
				};
			case null, default -> value;
		};
	}

	private String hidden() {
		hidAReference = true;
		return REFERENCE;
	}

	/** Each character stays at its index, because the error of a secret has the position of its reference. */
	private Object readableExpression(Map<?, ?> object, String text, Expression tree) {
		StringBuilder readable = new StringBuilder(text);
		for (Expression part : tree.parts()) {
			if (part instanceof Expression.Reference(int start, int end) && !isCorrect(text.substring(start, end))) {
				readable.replace(start, end, EMPTY_TEXT + " ".repeat(end - start - EMPTY_TEXT.length()));
				hidAReference = true;
			}
		}
		// A new object also without a change: JsonCopy then does not read the text of the expression as a text with
		// references.
		Map<Object, Object> copy = new LinkedHashMap<>(object);
		copy.put(OpenValueReader.EXPRESSION, readable.toString());
		return copy;
	}

	private static boolean isCorrect(String reference) {
		return WorkflowReference.readText(reference).iterator().next() instanceof Found;
	}

	/**
	 * The other characters stay, because the {@code :name} parts of a URL can be between its references. The name of a
	 * global variable stays, because it tells if the variable is a secret one.
	 */
	private String readableText(String text) {
		StringBuilder readable = new StringBuilder();
		boolean incorrect = false;
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			incorrect |= part instanceof WorkflowReference.Incorrect;
			readable.append(switch (part) {
				case WorkflowReference.Text(String characters) ->
					characters.replace(OpenValueReader.REFERENCE_START, ESCAPED_REFERENCE_START);
				case Found(GlobalParam variable) ->
					OpenValueReader.REFERENCE_START + Alias.GLOBAL + "." + variable.name() + "}";
				case Found _, WorkflowReference.Incorrect _ -> REFERENCE;
			});
		}
		hidAReference |= incorrect;
		return incorrect ? readable.toString() : text;
	}

}
