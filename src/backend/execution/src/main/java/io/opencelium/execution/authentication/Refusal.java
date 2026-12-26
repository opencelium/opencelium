package io.opencelium.execution.authentication;

/** The reason why a request of a run of the authentication steps cannot go out. */
public sealed interface Refusal permits RunOutcome.NoAddress, RunOutcome.NewAddress, Refusal.IncorrectValue {

	/** A value gives the request an incorrect header, or the request or a value of it is above a limit. */
	record IncorrectValue() implements Refusal {

	}

}
