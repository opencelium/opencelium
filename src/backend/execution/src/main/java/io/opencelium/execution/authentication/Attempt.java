package io.opencelium.execution.authentication;

import io.opencelium.execution.request.RequestOutcome;

sealed interface Attempt {

	record Made(RequestOutcome outcome, Long durationMs) implements Attempt {

	}

	record Refused(Refusal reason) implements Attempt {

	}

}
