package io.opencelium.execution.reference;

public sealed interface RoundSelector {

	default String text() {
		return switch (this) {
			case EachRound _ -> "[*]";
			case FixedRound(int number) -> "[" + number + "]";
			case SameRound(String loop) -> "[" + loop + "]";
		};
	}

	record EachRound() implements RoundSelector {

	}

	record FixedRound(int number) implements RoundSelector {

	}

	record SameRound(String loop) implements RoundSelector {

		@Override
		public String toString() {
			return "SameRound[]";
		}

	}

}
