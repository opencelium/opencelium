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

	/** A reference, which can also have a wrong form. */
	record Reference(int start, int end) implements Expression {

	}

	/** A placeholder, the value of an item of the connector of the node. */
	record Placeholder(int start, int end) implements Expression {

	}

	/** A quoted text. */
	record TextValue(String text) implements Expression {

		@Override
		public String toString() {
			return "TextValue[length=" + text.length() + "]";
		}

	}

	/** A number. */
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
	record ListValue(int start, List<Expression> elements) implements Expression {

		public ListValue {
			elements = List.copyOf(elements);
		}

	}

	/** A function with its arguments. */
	record FunctionCall(int start, ExpressionFunction function, List<Expression> arguments) implements Expression {

		public FunctionCall {
			arguments = List.copyOf(arguments);
		}

	}

	/**
	 * The operator {@code orElse}: the first value that is not missing and not {@code null}. It has no start, because it
	 * accepts each value and causes no error itself.
	 */
	record OrElse(List<Expression> values) implements Expression {

		public OrElse {
			values = List.copyOf(values);
		}

	}

	/**
	 * The opposite: {@code !} before a value, and {@code !} directly before the word of an operator, for example
	 * {@code !in}.
	 */
	record Not(int start, Expression value) implements Expression {

	}

	/** An operator between 2 values. */
	record Comparison(int start, ComparisonOperator operator, Expression left,
			Expression right) implements Expression {

	}

	/** The operator {@code matches}: the full text agrees with the pattern after the operator. */
	record Matches(int start, Expression value, PreparedPattern pattern) implements Expression {

	}

	/** The operator {@code exists}. */
	record Exists(int start, Expression value) implements Expression {

	}

	/** The operator {@code empty}. */
	record Empty(int start, Expression value) implements Expression {

	}

	/** The operator {@code &&}. */
	record And(List<Integer> starts, List<Expression> conditions) implements Expression {

		public And {
			starts = List.copyOf(starts);
			conditions = List.copyOf(conditions);
		}

	}

	/** The operator {@code ||}. */
	record Or(List<Integer> starts, List<Expression> conditions) implements Expression {

		public Or {
			starts = List.copyOf(starts);
			conditions = List.copyOf(conditions);
		}

	}

}
