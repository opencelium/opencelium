package io.opencelium.execution.ocel;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.execution.ocel.Expression.And;
import io.opencelium.execution.ocel.Expression.Comparison;
import io.opencelium.execution.ocel.Expression.Empty;
import io.opencelium.execution.ocel.Expression.Exists;
import io.opencelium.execution.ocel.Expression.FixedWord;
import io.opencelium.execution.ocel.Expression.FunctionCall;
import io.opencelium.execution.ocel.Expression.ListValue;
import io.opencelium.execution.ocel.Expression.Matches;
import io.opencelium.execution.ocel.Expression.Not;
import io.opencelium.execution.ocel.Expression.NumberValue;
import io.opencelium.execution.ocel.Expression.Or;
import io.opencelium.execution.ocel.Expression.OrElse;
import io.opencelium.execution.ocel.Expression.Placeholder;
import io.opencelium.execution.ocel.Expression.Reference;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.ocel.PreparationResult.IncorrectExpression;
import io.opencelium.execution.ocel.PreparationResult.IncorrectReference;
import io.opencelium.execution.ocel.PreparationResult.Prepared;
import io.opencelium.execution.ocel.ValueQuestion.ItemValue;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;

/**
 * An expression of a node in the form that each calculation uses: its tree, and each of its references after the read of
 * its form. The engine prepares an expression 1 time for a run, and all rounds of a LOOP use the result at the same time,
 * so it does not change. A text of a node can be a credential, so the text form shows no part of the expression.
 */
public final class PreparedExpression {

	private final Expression tree;

	/** The question of each reference and each placeholder by the index of its first character, in the order of the text. */
	private final Map<Integer, ValueQuestion> questions;

	private PreparedExpression(Expression tree, Map<Integer, ValueQuestion> questions) {
		this.tree = tree;
		this.questions = Collections.unmodifiableMap(questions);
	}

	/**
	 * Prepares 1 expression. It asks for no value of a run.
	 *
	 * @param text the full text of 1 expression, also a text that is not correct
	 * @return the prepared expression, or its first error
	 * @throws IllegalArgumentException when the expression is correct, but {@link Calculation} does not have one of its
	 *                                  operators or functions, at each depth. The message names this operator or
	 *                                  function, and it shows no quoted text of the expression.
	 */
	public static PreparationResult prepare(String text) {
		return switch (ExpressionReader.read(text)) {
			case ExpressionResult.Correct(Expression tree) -> prepare(text, tree);
			case ExpressionResult.Incorrect(ExpressionError error, int position) ->
				new IncorrectExpression(error, position);
		};
	}

	private static PreparationResult prepare(String text, Expression tree) {
		List<Expression> parts = tree.parts();
		Map<Integer, ValueQuestion> questions = new LinkedHashMap<>();
		for (Expression part : parts) {
			if (part instanceof Reference(int start, int end)) {
				if (!(WorkflowReference.readText(text.substring(start, end)).iterator().next() instanceof Found found)) {
					return new IncorrectReference(start);
				}
				questions.put(start, new ReferenceValue(found.reference()));
			}
			else if (part instanceof Placeholder(int start, int end)) {
				questions.put(start, new ItemValue(text.substring(start + 1, end - 1)));
			}
		}
		parts.forEach(PreparedExpression::refuseWithoutCalculation);
		return new Prepared(new PreparedExpression(tree, questions));
	}

	/** Refuses an operator or a function without a calculation, so that the error comes before the first calculation. */
	private static void refuseWithoutCalculation(Expression part) {
		switch (part) {
			case Comparison comparison when !hasCalculation(comparison.operator()) ->
				throw refusal("operator", Operator.textOf(comparison.operator()));
			case Matches _ -> throw refusal("operator", Operator.MATCHES.text());
			case FunctionCall call -> throw refusal("function", call.function().text());
			case Reference _, Placeholder _, TextValue _, NumberValue _, FixedWord _, ListValue _, OrElse _, Not _,
					Comparison _, Exists _, Empty _, And _, Or _ -> {
				// The calculation has these parts.
			}
		}
	}

	private static boolean hasCalculation(ComparisonOperator operator) {
		return switch (operator) {
			case EQUAL, NOT_EQUAL, LESS, LESS_OR_EQUAL, GREATER, GREATER_OR_EQUAL -> true;
			case CONTAINS, STARTS_WITH, ENDS_WITH, LIKE, IN -> false;
		};
	}

	private static IllegalArgumentException refusal(String kind, String name) {
		return new IllegalArgumentException("A calculation does not have the " + kind + " `" + name + "`.");
	}

	/**
	 * @return each reference of the expression in the order of the text, also a reference that a calculation does not
	 *         read. A placeholder and the characters of a quoted text are no reference.
	 */
	public List<WorkflowReference> references() {
		return questions.values()
			.stream()
			.filter(ReferenceValue.class::isInstance)
			.map(question -> ((ReferenceValue) question).reference())
			.toList();
	}

	Expression tree() {
		return tree;
	}

	/** @param start the index of the first character of a reference or of a placeholder of the tree */
	ValueQuestion questionAt(int start) {
		return questions.get(start);
	}

	/** Only the number: a reference and the name of an item are a part of the expression. */
	@Override
	public String toString() {
		return "PreparedExpression[questions=" + questions.size() + "]";
	}

}
