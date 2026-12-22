package io.opencelium.core.connector.values;

/** The value rule that an item breaks. */
public enum ValueProblem {

	/** The body gives a value for a name that is no item of the invoker. */
	UNKNOWN_ITEM("unknown-item"),

	/** The body gives a value for a private item. */
	PRIVATE_ITEM("private-item"),

	/** The value is no text: a number, a boolean, {@code null}, a JSON object or a JSON array. */
	NOT_TEXT("not-text"),

	/** The value has no character. */
	EMPTY_VALUE("empty-value"),

	/** The value of a protected item is the mask {@code ****}. */
	MASK_VALUE("mask-value"),

	/** A required item has no value and no default value. A value that is no text is {@link #NOT_TEXT} only. */
	MISSING_VALUE("missing-value"),

	/**
	 * The item holds a kept credential, and a change of a value by an OpenCelium user who is not the owner, or by the
	 * owner of a connector that moved from a deleted OpenCelium user, must give it again, as a text or as {@code null}.
	 * A public value counts when its text changes, and a protected value or a value in the secret storage counts each
	 * time the body gives it. Turning the TLS certificate check off counts too, and so does a change that sends the
	 * requests through another proxy.
	 */
	KEPT_CREDENTIAL("kept-credential");

	private final String code;

	ValueProblem(String code) {
		this.code = code;
	}

	/** @return the problem code of the error response: a fixed text, never the name of the constant */
	public String code() {
		return code;
	}

}
