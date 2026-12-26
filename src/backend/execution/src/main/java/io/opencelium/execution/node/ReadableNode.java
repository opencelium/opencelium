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

/**
 * Makes a node that the preparation can read from a node that has a script, or a reference or an expression with an
 * incorrect form. A correct value takes the place of each such value. Only a run gives the value of its field, so the
 * preparation does not examine this field, and it finds the errors of the other fields. A secret global variable in the
 * same text keeps its errors, but not in a script. The result is only for an examination: it is not the node of the
 * workflow, so nobody executes it.
 */
final class ReadableNode {

	/** A reference to the start data. Each field that accepts a text accepts it. */
	private static final String REFERENCE = "{#webhook.body}";

	/** The text that gives the 2 characters of {@link OpenValueReader#REFERENCE_START} and starts no reference. */
	private static final String ESCAPED_REFERENCE_START = "{##";

	/** An empty text in an expression. Each place of an expression that accepts a reference accepts it. */
	private static final String EMPTY_TEXT = "''";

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
			case Map<?, ?> object when object.get(OpenValueReader.EXPRESSION) instanceof String expression ->
				switch (ExpressionReader.read(expression)) {
					case ExpressionResult.Correct(Expression tree) -> readableExpression(object, expression, tree);
					case ExpressionResult.Incorrect _ -> REFERENCE;
				};
			case null, default -> value;
		};
	}

	/**
	 * Each character stays at its index, because the error of a secret has the position of its reference.
	 *
	 * @param object the object with the expression
	 * @return a new object, so nobody reads the text of the expression as a text with references
	 */
	private static Object readableExpression(Map<?, ?> object, String text, Expression tree) {
		StringBuilder readable = new StringBuilder(text);
		for (Expression part : tree.parts()) {
			if (part instanceof Expression.Reference(int start, int end) && !isCorrect(text.substring(start, end))) {
				// A reference has 3 characters or more.
				readable.replace(start, end, EMPTY_TEXT + " ".repeat(end - start - EMPTY_TEXT.length()));
			}
		}
		Map<Object, Object> copy = new LinkedHashMap<>(object);
		copy.put(OpenValueReader.EXPRESSION, readable.toString());
		return copy;
	}

	/** @param reference the text of 1 reference with its 2 braces */
	private static boolean isCorrect(String reference) {
		return WorkflowReference.readText(reference).iterator().next() instanceof Found;
	}

	/**
	 * A text without an incorrect reference stays as it is, so its correct references keep their own errors. In another
	 * text, each other character stays, because the {@code :name} parts of a URL can be between its references. The name of
	 * each global variable stays too, because it tells if the variable is secret.
	 */
	private static String readableText(String text) {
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
		return incorrect ? readable.toString() : text;
	}

}
