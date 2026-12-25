package io.opencelium.core.monitoring;

import java.util.Objects;

/**
 * A reason why a run failed.
 *
 * @param code    the code of the reason, which does not change, for example {@code start-too-late}
 * @param message the reason as a text for a person; it holds no secret and no value of a workflow
 */
public record RunError(String code, String message) {

	public RunError {
		Objects.requireNonNull(code, "code");
		Objects.requireNonNull(message, "message");
	}

}
