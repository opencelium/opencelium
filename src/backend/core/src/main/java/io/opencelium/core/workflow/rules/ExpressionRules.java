package io.opencelium.core.workflow.rules;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.execution.ocel.ExpressionError;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult.Incorrect;
import io.opencelium.execution.ocel.PatternBudget;

/**
 * The rules of the expressions of the nodes: the condition of an IF, the items of a LOOP, and each expression in the
 * values of a request. {@link ExpressionReader} reads each of them, so a run reads an expression in the same way. An
 * incorrect expression has 1 error, with the position of its first incorrect character.
 * <p>
 * In a request, an expression is an object with only the key {@value #EXPRESSION} and a text. Each other key that starts
 * with {@value #MARKER_START} is an error, so that a new marker never gets a second meaning in a stored workflow.
 * <p>
 * The patterns of an expression can need much time, and a workflow of a few MB has space for thousands of them. So the
 * patterns of a workflow have their limits together, and these rules read no more expressions above one of them.
 */
final class ExpressionRules {

	/** The start of each key that has a meaning for OpenCelium. */
	static final String MARKER_START = "$oc_";

	/** The key of an expression. */
	static final String EXPRESSION = "$oc_expr";

	private final Findings errors;

	/** The patterns of the expressions that the rules have read. */
	private final PatternBudget patterns = new PatternBudget();

	private ExpressionRules(Findings errors) {
		this.errors = errors;
	}

	/** @param draft the draft, a JSON object whose nodes can break each of their rules */
	static void examine(JsonPart draft, Findings errors) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (nodes.isObject()) {
			ExpressionRules rules = new ExpressionRules(errors);
			nodes.children().forEach(node -> NodeRules.typeOf(node).ifPresent(type -> rules.node(type, node)));
		}
	}

	private void node(NodeType type, JsonPart node) {
		switch (type) {
			case IF, LOOP -> NodeRules.partsWithReferences(node).forEach(this::expression);
			// 1 of the parts is the URL, a text. Only an object can hold an expression, so the rules find none in it.
			case OPERATION, REQUEST -> NodeRules.partsWithReferences(node).forEach(this::values);
			case PARALLEL -> {
			}
		}
	}

	/**
	 * Names each incorrect expression and each unknown marker in the value, at each depth. In an expression, each key
	 * beside {@value #EXPRESSION} is an unknown field. The levels of the draft are in their limit, so the recursion has
	 * a limit too.
	 *
	 * @param value any JSON value of the request of a node
	 */
	private void values(JsonPart value) {
		boolean isExpression = value.has(EXPRESSION);
		value.children().forEach(child -> {
			if (EXPRESSION.equals(child.step())) {
				expression(child);
			}
			else if (child.step() instanceof String key && key.startsWith(MARKER_START)) {
				errors.add(child, CheckCode.UNKNOWN_MARKER);
			}
			else if (isExpression) {
				errors.add(child, CheckCode.UNKNOWN_FIELD);
			}
			else {
				values(child);
			}
		});
	}

	/** The rules of the fields give the error of a text that the database does not keep. */
	private void expression(JsonPart part) {
		ValueRules.textType(part, errors).filter(StoredJson::keepsText).ifPresent(text -> language(part, text));
	}

	/** Reads the expression only when 1 more error has space and the patterns before it are inside their limits. */
	private void language(JsonPart part, String text) {
		if (!errors.isFull() && !patterns.isExceeded()
				&& ExpressionReader.read(text, patterns) instanceof Incorrect(ExpressionError error, int position)) {
			errors.add(part, codeOf(error), position);
		}
	}

	private static CheckCode codeOf(ExpressionError error) {
		return switch (error) {
			case SYNTAX -> CheckCode.INVALID_EXPRESSION;
			case FUNCTION -> CheckCode.EXPRESSION_FUNCTION;
			case PATTERN -> CheckCode.EXPRESSION_PATTERN;
			case OUTSIDE_LIMITS -> CheckCode.EXPRESSION_OUTSIDE_LIMITS;
		};
	}

}
