package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public sealed interface Expression {

	/** Without the pattern of {@link Matches}: a caller that looks for a text must examine it too. */
	default List<Expression> parts() {
		List<Expression> parts = new ArrayList<>();
		addPartsTo(parts);
		return parts;
	}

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

	/** The reader finds only the end of a reference, so its form can be wrong. */
	record Reference(int start, int end) implements Expression {

	}

	record Placeholder(int start, int end) implements Expression {

	}

	record TextValue(String text) implements Expression {

		/** Without the text: an expression can hold a credential, and a log line can show the text of a record. */
		@Override
		public String toString() {
			return "TextValue[length=" + text.length() + "]";
		}

	}

	record NumberValue(BigDecimal number) implements Expression {

		/** Without the digits: a number can be a part of a credential too, for example a PIN. */
		@Override
		public String toString() {
			return "NumberValue[]";
		}

	}

	enum FixedWord implements Expression {

		TRUE, FALSE, NULL

	}

	record ListValue(int start, List<Expression> elements) implements Expression {

		public ListValue {
			elements = List.copyOf(elements);
		}

	}

	record FunctionCall(int start, ExpressionFunction function, List<Expression> arguments) implements Expression {

		public FunctionCall {
			arguments = List.copyOf(arguments);
		}

	}

	record OrElse(List<Expression> values) implements Expression {

		public OrElse {
			values = List.copyOf(values);
		}

	}

	record Not(int start, Expression value) implements Expression {

	}

	record Comparison(int start, ComparisonOperator operator, Expression left,
			Expression right) implements Expression {

	}

	record Matches(int start, Expression value, PreparedPattern pattern) implements Expression {

	}

	record Exists(int start, Expression value) implements Expression {

	}

	record Empty(int start, Expression value) implements Expression {

	}

	record And(List<Integer> starts, List<Expression> conditions) implements Expression {

		public And {
			starts = List.copyOf(starts);
			conditions = List.copyOf(conditions);
		}

	}

	record Or(List<Integer> starts, List<Expression> conditions) implements Expression {

		public Or {
			starts = List.copyOf(starts);
			conditions = List.copyOf(conditions);
		}

	}

}
