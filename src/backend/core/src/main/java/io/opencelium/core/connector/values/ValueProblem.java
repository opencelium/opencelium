package io.opencelium.core.connector.values;

public enum ValueProblem {

	UNKNOWN_ITEM("unknown-item"),

	PRIVATE_ITEM("private-item"),

	NOT_TEXT("not-text"),

	EMPTY_VALUE("empty-value"),

	MASK_VALUE("mask-value"),

	MISSING_VALUE("missing-value"),

	KEPT_CREDENTIAL("kept-credential");

	private final String code;

	ValueProblem(String code) {
		this.code = code;
	}

	public String code() {
		return code;
	}

}
