package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.List;

/**
 * 1 part of the tree of a correct expression. A part holds the parts that a calculation needs first, so the tree shows
 * the levels of the operators, and parentheses need no part of their own.
 * <p>
 * An index counts the characters of the full expression from 0. A character is 1 UTF-16 unit.
 */
public sealed interface Expression {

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
	 * @param elements the elements in the order of the text; empty for a list without an element
	 */
	record ListValue(List<Expression> elements) implements Expression {

		public ListValue {
			elements = List.copyOf(elements);
		}

	}

	/**
	 * A function with its arguments.
	 *
	 * @param function  the function
	 * @param arguments the arguments in the order of the text
	 */
	record FunctionCall(ExpressionFunction function, List<Expression> arguments) implements Expression {

		public FunctionCall {
			arguments = List.copyOf(arguments);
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
	 * @param value the value, or the part with the operator
	 */
	record Not(Expression value) implements Expression {

	}

	/**
	 * An operator between 2 values.
	 *
	 * @param operator the operator
	 * @param left     the value before it
	 * @param right    the value after it
	 */
	record Comparison(ComparisonOperator operator, Expression left, Expression right) implements Expression {

	}

	/**
	 * The operator {@code matches}: the full text agrees with the pattern after the operator.
	 *
	 * @param value   the value before it
	 * @param pattern the pattern after it
	 */
	record Matches(Expression value, PreparedPattern pattern) implements Expression {

	}

	/**
	 * The operator {@code exists}.
	 *
	 * @param value the value before it
	 */
	record Exists(Expression value) implements Expression {

	}

	/**
	 * The operator {@code empty}.
	 *
	 * @param value the value before it
	 */
	record Empty(Expression value) implements Expression {

	}

	/**
	 * The operator {@code &&}.
	 *
	 * @param conditions 2 conditions or more, in the order of the text
	 */
	record And(List<Expression> conditions) implements Expression {

		public And {
			conditions = List.copyOf(conditions);
		}

	}

	/**
	 * The operator {@code ||}.
	 *
	 * @param conditions 2 conditions or more, in the order of the text
	 */
	record Or(List<Expression> conditions) implements Expression {

		public Or {
			conditions = List.copyOf(conditions);
		}

	}

}
