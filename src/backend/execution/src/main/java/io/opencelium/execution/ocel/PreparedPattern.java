package io.opencelium.execution.ocel;

/**
 * A correct pattern in the form that a comparison uses, so that a later use reads no text again. It does not show the
 * pattern, because a text of a node can be a credential.
 */
public final class PreparedPattern {

	PreparedPattern() {
		throw new UnsupportedOperationException();
	}

	/** @return {@code true} when the full text agrees with the pattern */
	public boolean isFullMatch(String text) {
		throw new UnsupportedOperationException();
	}

}
