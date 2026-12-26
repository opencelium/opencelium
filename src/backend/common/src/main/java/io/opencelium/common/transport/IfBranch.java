package io.opencelium.common.transport;

import java.util.Arrays;
import java.util.Optional;

/** The branch of an IF that a run executes. */
public enum IfBranch {

	/** The entries for a condition that is true. */
	THEN("then"),

	/** The entries for a condition that is false. */
	ELSE("else");

	private final String text;

	IfBranch(String text) {
		this.text = text;
	}

	/** @return the name of the branch in a workflow and in a run record: a fixed text, never the name of the constant */
	public String text() {
		return text;
	}

	/**
	 * @param text the name of a branch, for example {@code then}; the comparison is exact
	 * @return the branch with the name; empty when no branch has it
	 */
	public static Optional<IfBranch> of(String text) {
		return Arrays.stream(values()).filter(branch -> branch.text.equals(text)).findFirst();
	}

}
