package io.opencelium.execution.authentication;

public sealed interface Refusal permits RunOutcome.NoAddress, RunOutcome.NewAddress, Refusal.IncorrectValue {

	record IncorrectValue() implements Refusal {

	}

}
