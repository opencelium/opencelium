package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 1 part of the tree of a correct expression. A part holds the parts that a calculation needs first, so the tree shows
 * the levels of the operators, and parentheses need no part of their own.
 * <p>
 * An index counts the characters of the full expression from 0. A character is 1 UTF-16 unit.
 */
public sealed interface Expression {

	/**
	 * Gives the tree as a list, for a caller that looks for 1 kind of a part at each depth. The pattern of
	 * {@link Matches} is no part of its own.
	 *
	 * @return this part and then each part in it, in the order of the text; a part comes before the parts in it
	 */
	default List<Expression> parts() {
		List<Expression> parts = new ArrayList<>();
		addPartsTo(parts);
		return parts;
	}

	/** The reader limits the parts in each other, so the recursion has a limit too. */
	private void addPartsTo(List<Expression> parts) {
		parts.add(this);
		partsInside().forEach(part -> part.addPartsTo(parts));
	}

	private List<Expression> partsInside() {
		return switch (this) {
			case Reference _, Placeholder _, TextValue _, NumberValue _, FixedWord _ -> List.of();
			case ListValue(_, List<Expression> elements) -> elements;
			case FunctionCall(_, _, List<Expression> arguments) -> arguments;
			case OrElse(List<Expression> values) -> values;
			case Not(_, Expression value) -> List.of(value);
			case Comparison(_, _, Expression left, Expression right) -> List.of(left, right);
			case Matches(_, Expression value, _) -> List.of(value);
			case Exists(_, Expression value) -> List.of(value);
			case Empty(_, Expression value) -> List.of(value);
			case And(_, List<Expression> conditions) -> conditions;
			case Or(_, List<Expression> conditions) -> conditions;
		};
	}

	/**
	 * A reference, which can also have a wrong form.
	 *
	 * @param start the index of its opening brace
	 * @param end   the index after its closing brace
	 */
	record Reference(int start, int end) implements Expression {

	}

	/**
	 * A placeholder, the value of an item of the connector of the node.
	 *
	 * @param start the index of its opening brace
	 * @param end   the index after its closing brace
	 */
	record Placeholder(int start, int end) implements Expression {

	}

	/**
	 * A quoted text.
	 *
	 * @param text the characters between the quotes, with a quote and a backslash in place of their escapes
	 */
	record TextValue(String text) implements Expression {

		@Override
		public String toString() {
			return "TextValue[length=" + text.length() + "]";
		}

	}

	/**
	 * A number.
	 *
	 * @param number the value with the digits of the expression
	 */
	record NumberValue(BigDecimal number) implements Expression {

		/** Without the digits: a number can be a part of a credential, for example a PIN. */
		@Override
		public String toString() {
			return "NumberValue[]";
		}

	}

	/** A word with a fixed value: {@code true}, {@code false} or {@code null}. */
	enum FixedWord implements Expression {

		TRUE, FALSE, NULL

	}

	/**
	 * A list.
	 *
	 * @param start    the index of its opening bracket
	 * @param elements the elements in the order of the text; empty for a list without an element
	 */
	record ListValue(int start, List<Expression> elements) implements Expression {

		public ListValue {
			elements = List.copyOf(elements);
		}

		/** Without the start, which {@link ExpressionReader} does not give yet. */
		ListValue(List<Expression> elements) {
			this(-1, elements);
		}

	}

	/**
	 * A function with its arguments.
	 *
	 * @param start     the index of the first character of its name
	 * @param function  the function
	 * @param arguments the arguments in the order of the text
	 */
	record FunctionCall(int start, ExpressionFunction function, List<Expression> arguments) implements Expression {

		public FunctionCall {
			arguments = List.copyOf(arguments);
		}

		/** Without the start, which {@link ExpressionReader} does not give yet. */
		FunctionCall(ExpressionFunction function, List<Expression> arguments) {
			this(-1, function, arguments);
		}

	}

	/**
	 * The operator {@code orElse}: the first value that is not missing and not {@code null}.
	 *
	 * @param values 2 values or more, in the order of the text
	 */
	record OrElse(List<Expression> values) implements Expression {

		public OrElse {
			values = List.copyOf(values);
		}

	}

	/**
	 * The opposite: {@code !} before a value, and {@code !} directly before the word of an operator, for example
	 * {@code !in}.
	 *
	 * @param start the index of the {@code !}
	 * @param value the value, or the part with the operator
	 */
	record Not(int start, Expression value) implements Expression {

		/** Without the start, which {@link ExpressionReader} does not give yet. */
		Not(Expression value) {
			this(-1, value);
		}

	}

	/**
	 * An operator between 2 values.
	 *
	 * @param start    the index of the first character of the operator, which is the {@code !} for the opposite
	 * @param operator the operator
	 * @param left     the value before it
	 * @param right    the value after it
	 */
	record Comparison(int start, ComparisonOperator operator, Expression left,
			Expression right) implements Expression {

		/** Without the start, which {@link ExpressionReader} does not give yet. */
		Comparison(ComparisonOperator operator, Expression left, Expression right) {
			this(-1, operator, left, right);
		}

	}

	/**
	 * The operator {@code matches}: the full text agrees with the pattern after the operator.
	 *
	 * @param start   the index of the first character of the operator, which is the {@code !} for the opposite
	 * @param value   the value before it
	 * @param pattern the pattern after it
	 */
	record Matches(int start, Expression value, PreparedPattern pattern) implements Expression {

		/** Without the start, which {@link ExpressionReader} does not give yet. */
		Matches(Expression value, PreparedPattern pattern) {
			this(-1, value, pattern);
		}

	}

	/**
	 * The operator {@code exists}.
	 *
	 * @param start the index of the first character of the operator, which is the {@code !} for the opposite
	 * @param value the value before it
	 */
	record Exists(int start, Expression value) implements Expression {

		/** Without the start, which {@link ExpressionReader} does not give yet. */
		Exists(Expression value) {
			this(-1, value);
		}

	}

	/**
	 * The operator {@code empty}.
	 *
	 * @param start the index of the first character of the operator, which is the {@code !} for the opposite
	 * @param value the value before it
	 */
	record Empty(int start, Expression value) implements Expression {

		/** Without the start, which {@link ExpressionReader} does not give yet. */
		Empty(Expression value) {
			this(-1, value);
		}

	}

	/**
	 * The operator {@code &&}.
	 *
	 * @param starts     the index of the first character of each operator between 2 conditions, in the order of the text
	 * @param conditions 2 conditions or more, in the order of the text
	 */
	record And(List<Integer> starts, List<Expression> conditions) implements Expression {

		public And {
			conditions = List.copyOf(conditions);
		}

		/** Without the starts, which {@link ExpressionReader} does not give yet. */
		And(List<Expression> conditions) {
			this(List.of(), conditions);
		}

	}

	/**
	 * The operator {@code ||}.
	 *
	 * @param starts     the index of the first character of each operator between 2 conditions, in the order of the text
	 * @param conditions 2 conditions or more, in the order of the text
	 */
	record Or(List<Integer> starts, List<Expression> conditions) implements Expression {

		public Or {
			conditions = List.copyOf(conditions);
		}

		/** Without the starts, which {@link ExpressionReader} does not give yet. */
		Or(List<Expression> conditions) {
			this(List.of(), conditions);
		}

	}

}
