package io.opencelium.execution.reference;

/** Says which round of a LOOP a reference reads, for a node in the LOOP and a reader after the LOOP. */
public sealed interface RoundSelector {

	/** {@code [*]}: the value of each round. */
	record EachRound() implements RoundSelector {

	}

	/**
	 * A number, for example {@code [0]}.
	 *
	 * @param number the number of the round; {@code -1} is the last round
	 */
	record FixedRound(int number) implements RoundSelector {

	}

	/**
	 * An index, for example <code>[{#loop_2.index}]</code>: the round with the number of the current round of another
	 * LOOP.
	 *
	 * @param loop the alias of the other LOOP, which is around the reader
	 */
	record SameRound(String loop) implements RoundSelector {

		@Override
		public String toString() {
			return "SameRound[]";
		}

	}

}
