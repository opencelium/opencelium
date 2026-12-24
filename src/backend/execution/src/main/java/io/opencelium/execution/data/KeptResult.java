package io.opencelium.execution.data;

import java.util.List;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.PathValue;

/** What a run has for a reference, before the evaluation that gives the answer. */
sealed interface KeptResult {

	/**
	 * 1 result.
	 *
	 * @param value the value of the reference as a JSON text, a number of a round, or the reason why a path gave no
	 *              value. For a path that the answer evaluates, it is the text of the full part or of the element.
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
	 * A secret global variable. The run keeps no plaintext, so each answer gets it again and evaluates the path of the
	 * reference in it.
	 *
	 * @param plaintext the operation of the engine that gives the plaintext. It can need some time, so the caller must hold
	 *                  no lock.
	 */
	record SecretVariable(Supplier<String> plaintext) implements KeptResult {

		/** Nothing of the operation: its own text can show the plaintext. */
		@Override
		public String toString() {
			return "SecretVariable[]";
		}

	}

	/** A part of a request that got the value of a secret global variable. The run has nothing of the part. */
	record SecretPart() implements KeptResult {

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
