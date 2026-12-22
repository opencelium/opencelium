package io.opencelium.core.workflow.rules;

/**
 * The rules of the expressions in the request of a node. An expression is an object with only the key
 * {@value #EXPRESSION} and a text. Each other key that starts with {@value #MARKER_START} is an error, so that a new
 * marker never gets a second meaning in a stored workflow. The rules do not read the text of an expression, and the
 * limits of the draft examine its characters, as those of each other text of a request.
 */
final class ExpressionRules {

	/** The start of each key that has a meaning for OpenCelium. */
	static final String MARKER_START = "$oc_";

	/** The key of an expression. */
	static final String EXPRESSION = "$oc_expr";

	private ExpressionRules() {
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
				ValueRules.textType(child, errors);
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

}
