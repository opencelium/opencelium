package io.opencelium.execution.reference;

public sealed interface RoundSelector {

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
