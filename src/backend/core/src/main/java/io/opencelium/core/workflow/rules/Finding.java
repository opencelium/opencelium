package io.opencelium.core.workflow.rules;

import org.jspecify.annotations.Nullable;

/**
 * The message must hold no value of the workflow, which can be a credential. Only the cause of a syntax error can
 * repeat a word of the code of a script.
 */
public record Finding(String alias, String path, CheckCode code, String message, @Nullable Integer position,
		@Nullable Integer line, @Nullable OpenPlaceCause cause) {

	/**
	 * Without the path, which repeats keys of the body, and without the message: a log line can show the text of a
	 * record.
	 */
	@Override
	public String toString() {
		return "Finding[code=" + code + ", line=" + line + "]";
	}

}
