package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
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
import io.opencelium.execution.ocel.PartValue.Missing;
import io.opencelium.execution.ocel.PartValue.Present;
import io.opencelium.execution.ocel.ReadingPlace.Field;
import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;
import io.opencelium.execution.ocel.ReadingPlace.ListElement;
import io.opencelium.execution.ocel.ReadingPlace.OperatorSide;
import io.opencelium.execution.ocel.ReadingPlace.Side;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * 1 calculation: it walks through the tree of a prepared expression with the values of 1 node. It reads the parts from
 * left to right, and it asks the run for a value only when the result needs that value. A
 * {@link FailedCalculationException} ends the walk at the first error. The {@link CalculationMeter} gives this exception
 * above a limit: it gets each value directly after the answer of the run, so the calculation asks for no other value when
 * the memory is full.
 * <p>
 * A part that reads a value examines the secret mark before the type and the content. So the error is the same for each
 * content of a secret.
 * <p>
 * The reader of an expression limits the parts in each other, and a chain of 1 operator is 1 part. So this recursion does
 * not fill the stack of the thread.
 */
final class TreeCalculation {

	private static final Field CONDITION = new Field("condition");

	private static final Field ITEMS = new Field("items");

	private static final String NOT = "!";

	private final PreparedExpression expression;

	private final RunValues values;

	private final CalculationMeter meter;

	TreeCalculation(PreparedExpression expression, RunValues values, CalculationMeter meter) {
		this.expression = expression;
		this.values = values;
		this.meter = meter;
	}

	/** @return the value of the expression as the condition of an IF */
	boolean condition() {
		return truthValueOf(expression.tree(), CONDITION);
	}

	/** @return the value of the expression as the items of a LOOP; an empty list for the value {@code null} */
	List<?> items() {
		return switch (valueOf(expression.tree(), ITEMS)) {
			case null -> List.of();
			case List<?> list -> list;
			case Object other ->
				throw FailedCalculationException.wrongType(ITEMS, "a list or `null`", ValueType.of(other));
		};
	}

	/** @return the value of the expression, also with the secret mark */
	Present value() {
		return presentOf(calculate(expression.tree()));
	}

	private PartValue calculate(Expression part) {
		return switch (part) {
			case Reference(int start, _) -> answerAt(start);
			case Placeholder(int start, _) -> answerAt(start);
			case TextValue(String text) -> plain(text);
			case NumberValue(BigDecimal number) -> plain(number);
			case FixedWord.TRUE -> plain(true);
			case FixedWord.FALSE -> plain(false);
			case FixedWord.NULL -> plain(null);
			case ListValue(int start, List<Expression> elements) -> plain(listOf(start, elements));
			case OrElse(List<Expression> sides) -> firstOf(sides);
			case Not(int start, Expression value) ->
				plain(!truthValueOf(value, new OperatorSide(NOT, Side.ONLY, start)));
			case Exists(int start, Expression value) -> plain(valueOrNullOf(value, Operator.EXISTS, start) != null);
			case Empty(int start, Expression value) -> plain(isEmpty(valueOrNullOf(value, Operator.EMPTY, start)));
			case And(List<Integer> starts, List<Expression> sides) -> plain(!hasSide(false, Operator.AND, starts, sides));
			case Or(List<Integer> starts, List<Expression> sides) -> plain(hasSide(true, Operator.OR, starts, sides));
			case Comparison comparison -> plain(isTrue(comparison));
			case Matches(int start, Expression value, PreparedPattern pattern) ->
				plain(agreesWith(pattern, value, new OperatorSide(Operator.MATCHES.text(), Side.ONLY, start)));
			case FunctionCall(int start, ExpressionFunction function, List<Expression> arguments) ->
				plain(resultOf(function, start, arguments));
		};
	}

	/** @param start the start of a reference or of a placeholder */
	private PartValue answerAt(int start) {
		ValueQuestion question = expression.questionAt(start);
		return switch (meter.withoutTime(() -> values.answer(question))) {
			case ValueAnswer.Value(Object value, boolean secret) -> {
				meter.addValue(value, start);
				yield new Present(value, secret);
			}
			case ValueAnswer.Missing(MissingReason reason) ->
				acceptsAMissingValue(question) ? plain(null) : new Missing(reason, start);
			case ValueAnswer.SecretInRequest _ -> throw FailedCalculationException.secretInRequest(start);
			case ValueAnswer.AboveLimit(ExceededLimit limit) ->
				throw FailedCalculationException.aboveLimit(limit, start);
		};
	}

	private static boolean acceptsAMissingValue(ValueQuestion question) {
		return switch (question) {
			case ValueQuestion.ReferenceValue(WorkflowReference reference) -> reference.optional();
			case ValueQuestion.ItemValue _ -> false;
		};
	}

	/** @return the elements in a list that does not change and can hold {@code null} */
	private List<Object> listOf(int start, List<Expression> elements) {
		ReadingPlace place = new ListElement(start);
		meter.addBytes(MemoryEstimate.ofList(elements.size()), start);
		List<Object> list = new ArrayList<>(elements.size());
		for (Expression element : elements) {
			list.add(valueOf(element, place));
		}
		return Collections.unmodifiableList(list);
	}

	/** @return the first side with a value other than {@code null}, or else the last side, which can also be missing */
	private PartValue firstOf(List<Expression> sides) {
		for (Expression side : sides.subList(0, sides.size() - 1)) {
			if (calculate(side) instanceof Present present && present.value() != null) {
				return present;
			}
		}
		return calculate(sides.getLast());
	}

	/**
	 * Reads the sides of a chain up to the first one with the truth value. The operator before a side reads it as its right
	 * value, and the first operator also reads the side before it.
	 */
	private boolean hasSide(boolean truth, Operator operator, List<Integer> starts, List<Expression> sides) {
		for (int i = 0; i < sides.size(); i++) {
			ReadingPlace place = i == 0 ? new OperatorSide(operator.text(), Side.LEFT, starts.getFirst())
					: new OperatorSide(operator.text(), Side.RIGHT, starts.get(i - 1));
			if (truthValueOf(sides.get(i), place) == truth) {
				return true;
			}
		}
		return false;
	}

	private boolean isTrue(Comparison comparison) {
		return switch (comparison.operator()) {
			case EQUAL -> hasEqualSides(comparison);
			case NOT_EQUAL -> !hasEqualSides(comparison);
			case LESS -> orderOfTheSides(comparison) < 0;
			case LESS_OR_EQUAL -> orderOfTheSides(comparison) <= 0;
			case GREATER -> orderOfTheSides(comparison) > 0;
			case GREATER_OR_EQUAL -> orderOfTheSides(comparison) >= 0;
			case CONTAINS -> searchOf(comparison).contains();
			case STARTS_WITH -> searchOf(comparison).startsWith();
			case ENDS_WITH -> searchOf(comparison).endsWith();
			case LIKE -> searchOf(comparison).isLike();
			case IN -> searchOf(comparison).isIn();
		};
	}

	private boolean hasEqualSides(Comparison comparison) {
		OperatorSide left = sideOf(comparison, Side.LEFT);
		OperatorSide right = sideOf(comparison, Side.RIGHT);
		Object leftValue = valueOf(comparison.left(), left);
		Object rightValue = valueOf(comparison.right(), right);
		return new ValueEquality(left, right, meter).areEqual(leftValue, rightValue);
	}

	/**
	 * Reads the 2 sides as numbers. A left side without a number is the first error, so the right side comes after it.
	 *
	 * @return a negative number when the left number is smaller, 0 when they are equal, and else a positive number
	 */
	private int orderOfTheSides(Comparison comparison) {
		BigDecimal left = numberOf(comparison.left(), sideOf(comparison, Side.LEFT));
		BigDecimal right = numberOf(comparison.right(), sideOf(comparison, Side.RIGHT));
		return left.compareTo(right);
	}

	private BigDecimal numberOf(Expression part, OperatorSide side) {
		return NumberReader.numberOf(valueOf(part, side), side, meter);
	}

	/** Each function with a rule has 1 argument. The value of the function has no secret mark, because it accepts none. */
	private Object resultOf(ExpressionFunction function, int start, List<Expression> arguments) {
		FunctionRule rule = function.rule()
			.orElseThrow(() -> new IllegalStateException("The preparation refuses a function without a rule."));
		FunctionArgument place = new FunctionArgument(function.text(), start);
		return rule.resultOf(valueOf(arguments.getFirst(), place), place, meter);
	}

	/** Reads the left side. The search itself reads the right side, because an error of the left value comes first. */
	private ValueSearch searchOf(Comparison comparison) {
		OperatorSide left = sideOf(comparison, Side.LEFT);
		OperatorSide right = sideOf(comparison, Side.RIGHT);
		return new ValueSearch(valueOf(comparison.left(), left), left, () -> valueOf(comparison.right(), right), right,
				meter);
	}

	private static OperatorSide sideOf(Comparison comparison, Side side) {
		return new OperatorSide(Operator.textOf(comparison.operator()), side, comparison.start());
	}

	/** Compares the text of a value with a pattern; {@code null} agrees with no pattern. */
	private boolean agreesWith(PreparedPattern pattern, Expression part, OperatorSide side) {
		Object value = valueOf(part, side);
		if (value == null) {
			return false;
		}
		CharSequence text = meter.withSteps(ValueText.of(value, side), side.position());
		meter.addBytes(pattern.bytesOfAComparison(), side.position());
		try {
			return pattern.isFullMatch(text);
		}
		catch (StackOverflowError tooDeep) {
			// The library calls itself for each repetition that can be empty. The stack is free again here, and only this
			// comparison has ended.
			throw FailedCalculationException.patternTooLarge(side);
		}
	}

	private boolean truthValueOf(Expression part, ReadingPlace place) {
		Object value = valueOf(part, place);
		if (value instanceof Boolean truth) {
			return truth;
		}
		throw FailedCalculationException.wrongType(place, "`true` and `false`", ValueType.of(value));
	}

	/** Reads a value for a place that accepts no missing value and does not copy the value with its secret mark. */
	private Object valueOf(Expression part, ReadingPlace place) {
		return withoutSecret(presentOf(calculate(part)), place);
	}

	/** Reads the value for an operator that accepts a missing value and gives it the same result as {@code null}. */
	private Object valueOrNullOf(Expression part, Operator operator, int start) {
		return switch (calculate(part)) {
			case Missing _ -> null;
			case Present present -> withoutSecret(present, new OperatorSide(operator.text(), Side.ONLY, start));
		};
	}

	private static Present presentOf(PartValue value) {
		return switch (value) {
			case Present present -> present;
			case Missing(MissingReason reason, int position) ->
				throw FailedCalculationException.missingValue(reason, position);
		};
	}

	private static Object withoutSecret(Present present, ReadingPlace place) {
		if (present.secret()) {
			throw FailedCalculationException.secretNotPermitted(place);
		}
		return present.value();
	}

	private static boolean isEmpty(Object value) {
		return switch (value) {
			case null -> true;
			case String text -> text.isEmpty();
			case List<?> list -> list.isEmpty();
			case Map<?, ?> object -> object.isEmpty();
			default -> false;
		};
	}

	private static Present plain(Object value) {
		return new Present(value, false);
	}

}
