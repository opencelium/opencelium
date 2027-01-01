package io.opencelium.core.workflow.legacy;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.opencelium.execution.ocel.Expression;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult;

import static org.assertj.core.api.Assertions.assertThat;

/// The form of an expression with each group shown. 2 expressions have the same form when only parentheses without an
/// effect are different, or when 1 has `a !like b` and the other has `!(a like b)`.
final class ConditionForm {

	/// In an expected expression, this pattern stands for each pattern.
	private static final String EACH_PATTERN = "'...'";

	private static final Pattern QUOTED_TEXT = Pattern.compile("'(?:[^'\\\\]|\\\\.)*'", Pattern.DOTALL);

	private final String text;

	private final boolean withPatterns;

	private ConditionForm(String text, boolean withPatterns) {
		this.text = text;
		this.withPatterns = withPatterns;
	}

	static void assertSame(String expression, String expected) {
		boolean withPatterns = !expected.contains(EACH_PATTERN);
		assertThat(new ConditionForm(expression, withPatterns).form()).as("the form of %s", expression)
			.isEqualTo(new ConditionForm(expected, withPatterns).form());
	}

	private String form() {
		ExpressionResult result = ExpressionReader.read(text);
		assertThat(result).as("the reading of %s", text).isInstanceOf(ExpressionResult.Correct.class);
		return of(((ExpressionResult.Correct) result).tree());
	}

	private String of(Expression part) {
		return switch (part) {
			case Expression.Reference(int start, int end) -> text.substring(start, end);
			case Expression.Placeholder(int start, int end) -> text.substring(start, end);
			case Expression.TextValue(String value) -> "'" + value + "'";
			case Expression.NumberValue(BigDecimal number) -> number.stripTrailingZeros().toPlainString();
			case Expression.FixedWord word -> word.name();
			case Expression.ListValue(_, List<Expression> elements) -> call("list", elements);
			case Expression.FunctionCall(_, var function, List<Expression> arguments) ->
				call(function.name(), arguments);
			case Expression.OrElse(List<Expression> values) -> call("orElse", values);
			case Expression.Not(_, Expression value) -> call("not", List.of(value));
			case Expression.Comparison(_, var operator, Expression left, Expression right) ->
				call(operator.name(), List.of(left, right));
			case Expression.Matches(int start, Expression value, _) ->
				"matches(" + of(value) + ", " + patternAfter(start) + ")";
			case Expression.Exists(_, Expression value) -> call("exists", List.of(value));
			case Expression.Empty(_, Expression value) -> call("empty", List.of(value));
			case Expression.And(_, List<Expression> conditions) ->
				call("and", conditions.stream().flatMap(ConditionForm::partsOfAnAnd).toList());
			case Expression.Or(_, List<Expression> conditions) ->
				call("or", conditions.stream().flatMap(ConditionForm::partsOfAnOr).toList());
		};
	}

	private String call(String name, List<Expression> arguments) {
		return arguments.stream().map(this::of).collect(Collectors.joining(", ", name + "(", ")"));
	}

	/// The tree does not show the text of a pattern.
	private String patternAfter(int start) {
		Matcher pattern = QUOTED_TEXT.matcher(text);
		assertThat(pattern.find(start)).as("the pattern after %s", start).isTrue();
		return withPatterns ? pattern.group() : EACH_PATTERN;
	}

	private static Stream<Expression> partsOfAnAnd(Expression part) {
		return part instanceof Expression.And(_, List<Expression> conditions)
				? conditions.stream().flatMap(ConditionForm::partsOfAnAnd) : Stream.of(part);
	}

	private static Stream<Expression> partsOfAnOr(Expression part) {
		return part instanceof Expression.Or(_, List<Expression> conditions)
				? conditions.stream().flatMap(ConditionForm::partsOfAnOr) : Stream.of(part);
	}

}
