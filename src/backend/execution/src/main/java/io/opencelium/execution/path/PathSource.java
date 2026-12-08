package io.opencelium.execution.path;

/**
 * The part of a response that a path reads: {@code body.$} reads the body, {@code header.$} reads the headers.
 */
public enum PathSource {

	/** The response body, the prefix {@code body.$}. */
	BODY("body."),

	/** The response headers, with names that are not case-sensitive, the prefix {@code header.$}. */
	HEADER("header.");

	private final String prefix;

	PathSource(String prefix) {
		this.prefix = prefix;
	}

	/** @return the text that starts a path of this source and ends before the {@code $}, for example {@code body.} */
	String prefix() {
		return prefix;
	}

}
