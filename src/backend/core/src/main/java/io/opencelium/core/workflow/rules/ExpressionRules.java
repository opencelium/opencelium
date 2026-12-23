package io.opencelium.core.workflow.rules;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.execution.ocel.ExpressionError;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult;

/**
 * The rules of the expressions of a node: the condition of an IF, the items of a LOOP, and each expression in the values
 * of a request. {@link ExpressionReader} reads each of them, so a run reads an expression in the same way. An incorrect
 * expression has 1 error, with the position of its first incorrect character.
 * <p>
 * In a request, an expression is an object with only the key {@value #EXPRESSION} and a text. Each other key that starts
 * with {@value #MARKER_START} is an error, so that a new marker never gets a second meaning in a stored workflow.
 */
final class ExpressionRules {

	/** The start of each key that has a meaning for OpenCelium. */
	static final String MARKER_START = "$oc_";

	/** The key of an expression. */
	static final String EXPRESSION = "$oc_expr";

	private ExpressionRules() {
	}

	/** The rule of a field that is always an expression. */
	static void field(JsonPart value, Findings errors) {
		ValueRules.text(value, errors).ifPresent(text -> language(value, text, errors));
	}

	/**
	 * Names each incorrect expression and each unknown marker in the value, at each depth. In an expression, each key
	 * beside {@value #EXPRESSION} is an unknown field. The levels of the draft are in their limit, so the recursion has
	 * a limit too.
	 *
	 * @param value any JSON value of the request of a node
	 */
	static void examine(JsonPart value, Findings errors) {
		boolean isExpression = value.has(EXPRESSION);
		value.children().forEach(child -> {
			if (EXPRESSION.equals(child.step())) {
				// The limits of the draft give the error of a text that the database does not keep.
				ValueRules.textType(child, errors)
					.filter(StoredJson::keepsText)
					.ifPresent(text -> language(child, text, errors));
			}
			else if (child.step() instanceof String key && key.startsWith(MARKER_START)) {
				errors.add(child, CheckCode.UNKNOWN_MARKER);
			}
			else if (isExpression) {
				errors.add(child, CheckCode.UNKNOWN_FIELD);
			}
			else {
				examine(child, errors);
			}
		});
	}

	/** A workflow has space for many expressions, so the rule reads none when no more error has space. */
	private static void language(JsonPart part, String text, Findings errors) {
		if (!errors.isFull()
				&& ExpressionReader.read(text) instanceof ExpressionResult.Incorrect(ExpressionError error, int position)) {
			errors.add(part, codeOf(error), position);
		}
	}

	private static CheckCode codeOf(ExpressionError error) {
		return switch (error) {
			case SYNTAX -> CheckCode.INVALID_EXPRESSION;
			case FUNCTION, PATTERN -> throw new UnsupportedOperationException();
			case OUTSIDE_LIMITS -> CheckCode.EXPRESSION_OUTSIDE_LIMITS;
		};
	}

}
