package io.opencelium.execution.reference;

/** Says which round of a LOOP a reference reads, for a node in the LOOP and a reader after the LOOP. */
public sealed interface RoundSelector {

	/** {@code [*]}: the value of each round. */
	record EachRound() implements RoundSelector {

	}

	/** A number, for example {@code [0]}. */
	record FixedRound(int number) implements RoundSelector {

	}

	/**
	 * An index, for example <code>[{#loop_2.index}]</code>: the round with the number of the current round of another
	 * LOOP.
	 */
	record SameRound(String loop) implements RoundSelector {

		@Override
		public String toString() {
			return "SameRound[]";
		}

	}

}
