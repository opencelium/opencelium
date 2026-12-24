package io.opencelium.execution.data;

import java.util.List;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.PathValue;

/** What a run has for a reference, before the evaluation that gives the answer. */
sealed interface KeptResult {

	/**
	 * 1 result.
	 *
	 * @param value the value of the reference as a JSON text, a number of a round, or the reason why a path gave no
	 *              value. For a path that the answer evaluates, it is the text of the full body or of the element.
	 */
	record Single(PathValue value) implements KeptResult {

	}

	/**
	 * No result.
	 *
	 * @param reason why the run has none
	 */
	record None(MissingReason reason) implements KeptResult {

	}

	/**
	 * A result for each round of a LOOP.
	 *
	 * @param rounds the results in the order of the rounds
	 */
	record EachRound(List<KeptResult> rounds) implements KeptResult {

		public EachRound {
			rounds = List.copyOf(rounds);
		}

	}

}
