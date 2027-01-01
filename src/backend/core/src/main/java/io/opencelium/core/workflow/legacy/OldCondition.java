package io.opencelium.core.workflow.legacy;

import java.util.List;

import org.jspecify.annotations.Nullable;

/// 1 part of an old condition. Its texts are texts of the file, so `toString()` shows none of them.
sealed interface OldCondition {

	enum Junction {

		AND("&&"),

		OR("||");

		private final String symbol;

		Junction(String symbol) {
			this.symbol = symbol;
		}

		String symbol() {
			return symbol;
		}

	}

	/// The longer sign comes first, because `<` is also the start of `<=`.
	enum Sign {

		NOT_EQUAL("!=", "!="),

		LESS_OR_EQUAL("<=", "<="),

		GREATER_OR_EQUAL(">=", ">="),

		EQUAL("=", "=="),

		LESS("<", "<"),

		GREATER(">", ">");

		private final String oldSymbol;

		private final String symbol;

		Sign(String oldSymbol, String symbol) {
			this.oldSymbol = oldSymbol;
			this.symbol = symbol;
		}

		String oldSymbol() {
			return oldSymbol;
		}

		String symbol() {
			return symbol;
		}

		boolean isEquality() {
			return this == EQUAL || this == NOT_EQUAL;
		}

	}

	record Chain(Junction junction, List<OldCondition> parts) implements OldCondition {

		public Chain {
			parts = List.copyOf(parts);
		}

	}

	record Compared(Sign sign, OldCondition left, OldCondition right) implements OldCondition {

	}

	record Opposite(OldCondition part) implements OldCondition {

	}

	/// `argument` is `null` for an operator with only a value.
	record Applied(OldOperator operator, OldCondition value,
			@Nullable OldCondition argument) implements OldCondition {

	}

	record Group(OldCondition inside) implements OldCondition {

	}

	record Text(String content) implements OldCondition {

		@Override
		public String toString() {
			return "Text[]";
		}

	}

	/// A number, `true`, `false` or `null`, written without quotes.
	record Word(String word) implements OldCondition {

		@Override
		public String toString() {
			return "Word[]";
		}

	}

	/// A reference, also when it is the full content of a quoted text.
	record Value(OldReference reference) implements OldCondition {

	}

}
