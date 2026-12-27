package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;

/**
 * The result of the condition of 1 IF, as far as the flow and the reports need it. It holds no value of the run except the
 * truth value, which the branch of the IF shows.
 */
public sealed interface ConditionOutcome {

	/**
	 * The condition has a truth value, and the flow continues in 1 of the 2 branches.
	 *
	 * @param value {@code true} for the branch {@code then}, {@code false} for the branch {@code else}
	 */
	record Calculated(boolean value) implements ConditionOutcome {

	}

	/**
	 * The condition has no truth value, and the flow starts no new node.
	 *
	 * @param errors the errors of the condition, at least 1, each with the alias of the IF
	 */
	record Failed(List<ReportedError> errors) implements ConditionOutcome {

		/** Copies the list, so that the outcome does not change after its constructor. */
		public Failed {
			errors = List.copyOf(errors);
		}

		/** A condition with 1 error, as each expression without a truth value has it. */
		public Failed(ReportedError error) {
			this(List.of(error));
		}

	}

	/**
	 * The stop of the run ended the calculation, or it came before the end of the script of the condition. So the IF selects
	 * no branch and the flow starts no new node.
	 */
	record Stopped() implements ConditionOutcome {

	}

}
