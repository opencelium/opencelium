package io.opencelium.execution.authentication;

/** The reason why a request of a run of the authentication steps cannot go out. */
public sealed interface Refusal permits RunOutcome.NoAddress, RunOutcome.NewAddress, Refusal.IncorrectValue {

	/**
	 * A value gives the request an incorrect header, or the request names an item above a limit of the computed items.
	 *
	 * @param cause the exception of the request code; its message shows no value
	 */
	record IncorrectValue(RuntimeException cause) implements Refusal {

	}

}
