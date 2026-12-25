package io.opencelium.execution.ocel;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import io.opencelium.execution.ocel.Expression.Placeholder;
import io.opencelium.execution.ocel.Expression.Reference;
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
	 */
	public static PreparationResult prepare(String text) {
		return switch (ExpressionReader.read(text)) {
			case ExpressionResult.Correct(Expression tree) -> prepare(text, tree);
			case ExpressionResult.Incorrect(ExpressionError error, int position) ->
				new IncorrectExpression(error, position);
		};
	}

	/**
	 * Gives the expression that is only this reference, for a caller that already has the reference from another text of a
	 * node. So nobody reads the text of the reference again.
	 */
	public static PreparedExpression ofReference(WorkflowReference reference) {
		return new PreparedExpression(new Reference(0, 0), Map.of(0, new ReferenceValue(reference)));
	}

	private static PreparationResult prepare(String text, Expression tree) {
		Map<Integer, ValueQuestion> questions = new LinkedHashMap<>();
		for (Expression part : tree.parts()) {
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
		return new Prepared(new PreparedExpression(tree, questions));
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

	/**
	 * Finds the place of a reference for a caller that names it in an error.
	 *
	 * @param isWanted tells which reference the caller looks for
	 * @return the index of the first character of the first such reference in the text of the expression; empty for none
	 */
	public Optional<Integer> positionOf(Predicate<WorkflowReference> isWanted) {
		return questions.entrySet()
			.stream()
			.filter(question -> question.getValue() instanceof ReferenceValue(WorkflowReference reference)
					&& isWanted.test(reference))
			.map(Map.Entry::getKey)
			.findFirst();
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
