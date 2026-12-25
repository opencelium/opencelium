package io.opencelium.core.workflow.rules;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.execution.ocel.Expression;
import io.opencelium.execution.ocel.ExpressionError;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult.Correct;
import io.opencelium.execution.ocel.ExpressionResult.Incorrect;
import io.opencelium.execution.ocel.PatternBudget;

/**
 * The rules of the expressions of the nodes: the text of the condition of an IF and of the items of a LOOP, and each
 * expression in the values of a request or of the inputs of a script. {@link ExpressionReader} reads each of them, so a
 * run reads an expression in the same way. An incorrect expression has 1 error, with the position of its first incorrect
 * character. A correct expression has a warning when a quoted text of it holds the start of a reference, because a run
 * replaces no reference there.
 * <p>
 * In a request and in an input, an expression is an object with only the key {@value #EXPRESSION} and a text. An object
 * with the key {@value ScriptRules#SCRIPT} is a script, and {@link ScriptRules} has the rules of its keys. Each other key
 * that starts with {@value #MARKER_START} is an error, so that a new marker never gets a second meaning in a stored
 * workflow.
 * <p>
 * The patterns of an expression can need much time, and a workflow of a few MB has space for thousands of them. So the
 * patterns of a workflow have their limits together, and these rules read no more expressions above one of them. For the
 * same reason, they read each expression 1 time and give the {@link CorrectExpressions} to the other rules.
 */
final class ExpressionRules {

	/** The start of each key that has a meaning for OpenCelium. */
	static final String MARKER_START = "$oc_";

	/** The key of an expression. */
	static final String EXPRESSION = "$oc_expr";

	private final Findings errors;

	/** The patterns of the expressions that the rules have read. */
	private final PatternBudget patterns = new PatternBudget();

	private final CorrectExpressions correct = new CorrectExpressions();

	private ExpressionRules(Findings errors) {
		this.errors = errors;
	}

	/**
	 * Reads each expression, also when no more error has space: the other rules and the warnings need the correct ones. The
	 * time for all expressions depends only on their length and on the limits of the patterns.
	 *
	 * @param draft   the draft, a JSON object whose nodes can break each of their rules
	 * @param scripts the scripts of the draft
	 * @return the correct expressions of the draft
	 */
	static CorrectExpressions examine(JsonPart draft, DraftScripts scripts, Findings errors) {
		ExpressionRules rules = new ExpressionRules(errors);
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (nodes.isObject()) {
			nodes.children().forEach(node -> NodeRules.typeOf(node).ifPresent(type -> rules.node(type, node)));
		}
		// The key of an input is its name and no marker, so only the value of each input can hold an expression.
		scripts.inputs().flatMap(ScriptRules::childrenOutsideScripts).forEach(rules::values);
		return rules.correct;
	}

	/**
	 * Names each expression with the start of a reference in a quoted text. This is an operation of its own, because a
	 * workflow can have more of these warnings than the result has space for.
	 */
	static void quotedReferences(CorrectExpressions expressions, Findings findings) {
		expressions.withQuotedReference()
			.forEach(expression -> findings.addWarning(expression, CheckCode.REFERENCE_IN_QUOTED_TEXT));
	}

	private void node(NodeType type, JsonPart node) {
		switch (type) {
			case IF, LOOP -> NodeRules.partsWithReferences(node).forEach(this::expression);
			// The URL and the media type are texts. Only an object can hold an expression, so the rules find none in them.
			case OPERATION, REQUEST -> NodeRules.partsWithReferences(node).forEach(this::values);
			case SCRIPT, PARALLEL -> {
			}
		}
	}

	/**
	 * Names each incorrect expression and each unknown marker in the value, at each depth outside a script. In an
	 * expression, each key beside {@value #EXPRESSION} is an unknown field. The levels of the draft are in their limit, so
	 * the recursion has a limit too.
	 *
	 * @param value any JSON value of the request of a node, or the value of an input of a script, that is no script itself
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
			else if (!ScriptRules.isScript(child)) {
				values(child);
			}
		});
	}

	/** The rules of the fields give the error of a text that the database does not keep. */
	private void expression(JsonPart part) {
		ValueRules.textType(part, errors).filter(StoredJson::keepsText).ifPresent(text -> language(part, text));
	}

	/** Reads the expression only when the patterns before it are inside their limits. */
	private void language(JsonPart part, String text) {
		if (patterns.isExceeded()) {
			return;
		}
		switch (ExpressionReader.read(text, patterns)) {
			case Correct(Expression tree) -> correct.add(part, tree);
			case Incorrect(ExpressionError error, int position) -> errors.add(part, codeOf(error), position);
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
