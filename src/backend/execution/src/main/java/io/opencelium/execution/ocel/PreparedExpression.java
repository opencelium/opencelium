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

public final class PreparedExpression {

	private final Expression tree;

	private final Map<Integer, ValueQuestion> questions;

	private PreparedExpression(Expression tree, Map<Integer, ValueQuestion> questions) {
		this.tree = tree;
		this.questions = Collections.unmodifiableMap(questions);
	}

	public static PreparationResult prepare(String text) {
		return switch (ExpressionReader.read(text)) {
			case ExpressionResult.Correct(Expression tree) -> prepare(text, tree);
			case ExpressionResult.Incorrect(ExpressionError error, int position) ->
				new IncorrectExpression(error, position);
		};
	}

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

	public List<WorkflowReference> references() {
		return questions.values()
			.stream()
			.filter(ReferenceValue.class::isInstance)
			.map(question -> ((ReferenceValue) question).reference())
			.toList();
	}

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

	ValueQuestion questionAt(int start) {
		return questions.get(start);
	}

	/** Only the number: an expression can hold a credential. */
	@Override
	public String toString() {
		return "PreparedExpression[questions=" + questions.size() + "]";
	}

}
