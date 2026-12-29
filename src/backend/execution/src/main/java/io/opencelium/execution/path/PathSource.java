package io.opencelium.execution.path;

/** The paths in stored invokers have these prefixes. */
public enum PathSource {

	BODY("body."),

	HEADER("header.");

	private final String prefix;

	PathSource(String prefix) {
		this.prefix = prefix;
	}

	String prefix() {
		return prefix;
	}

}
