package io.opencelium.common.transport;

import java.util.Arrays;
import java.util.Optional;

public enum IfBranch {

	THEN("then"),

	ELSE("else");

	/** The run records and the API have this text, so it must not change. */
	private final String text;

	IfBranch(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

	public static Optional<IfBranch> of(String text) {
		return Arrays.stream(values()).filter(branch -> branch.text.equals(text)).findFirst();
	}

}
