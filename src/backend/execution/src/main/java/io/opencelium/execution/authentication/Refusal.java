package io.opencelium.execution.authentication;

/** The reason why a request of a run of the authentication steps cannot go out. */
public sealed interface Refusal permits RunOutcome.NoAddress, RunOutcome.NewAddress, Refusal.IncorrectValue {

	/** A value gives the request an incorrect header, or the request names an item above a limit of the computed items. */
	record IncorrectValue() implements Refusal {

	}

}
