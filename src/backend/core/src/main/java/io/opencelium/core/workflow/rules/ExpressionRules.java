package io.opencelium.core.workflow.rules;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.execution.ocel.Expression;
import io.opencelium.execution.ocel.ExpressionError;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult.Correct;
import io.opencelium.execution.ocel.ExpressionResult.Incorrect;
import io.opencelium.execution.ocel.PatternBudget;

final class ExpressionRules {

	/**
	 * Stored workflows hold keys with this start. Each unknown one is an error, so that a later key does not get a
	 * meaning in a workflow that is stored already.
	 */
	static final String MARKER_START = "$oc_";

	static final String EXPRESSION = "$oc_expr";

	private final Findings errors;

	/**
	 * 1 budget for all expressions: a workflow of a few MB has space for thousands of patterns, which can need minutes.
	 */
	private final PatternBudget patterns = new PatternBudget();

	private final CorrectExpressions correct = new CorrectExpressions();

	private ExpressionRules(Findings errors) {
		this.errors = errors;
	}

	/**
	 * Does not stop when the findings are full: those of a stored workflow are always full for an error, and a read and
	 * a run still need each correct expression.
	 */
	static CorrectExpressions examine(JsonPart draft, DraftScripts scripts, Findings errors) {
		ExpressionRules rules = new ExpressionRules(errors);
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (nodes.isObject()) {
			nodes.children().forEach(node -> NodeRules.typeOf(node).ifPresent(type -> rules.node(type, node)));
		}
		scripts.inputs().flatMap(ScriptRules::childrenOutsideScripts).forEach(rules::values);
		return rules.correct;
	}

	static void quotedReferences(CorrectExpressions expressions, Findings findings) {
		expressions.withQuotedReference()
			.forEach(expression -> findings.addWarning(expression, CheckCode.REFERENCE_IN_QUOTED_TEXT));
	}

	private void node(NodeType type, JsonPart node) {
		switch (type) {
			case IF, LOOP -> NodeRules.partsWithReferences(node).forEach(this::expression);
			case OPERATION, REQUEST -> NodeRules.partsWithReferences(node).forEach(this::values);
			case SCRIPT, PARALLEL -> {
			}
		}
	}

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

	private void expression(JsonPart part) {
		ValueRules.textType(part, errors).filter(StoredJson::keepsText).ifPresent(text -> language(part, text));
	}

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
