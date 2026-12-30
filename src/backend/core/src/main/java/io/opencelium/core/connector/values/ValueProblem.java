package io.opencelium.core.connector.values;

public enum ValueProblem {

	UNKNOWN_ITEM("unknown-item"),

	PRIVATE_ITEM("private-item"),

	NOT_TEXT("not-text"),

	EMPTY_VALUE("empty-value"),

	MASK_VALUE("mask-value"),

	MISSING_VALUE("missing-value"),

	KEPT_CREDENTIAL("kept-credential"),

	INVALID_REFERENCE("invalid-reference"),

	UNCONFIRMED_REFERENCE("unconfirmed-reference"),

	GLOBAL_VARIABLE_NOT_USABLE("global-variable-not-usable"),

	TOO_MANY_REFERENCES("too-many-references"),

	NO_TLS_CERTIFICATE_CHECK("no-tls-certificate-check"),

	HTTP_BEHIND_OWN_PROXY("http-behind-own-proxy"),

	ADDRESS_NOT_OF_SECRET("address-not-of-secret");

	private final String code;

	ValueProblem(String code) {
		this.code = code;
	}

	public String code() {
		return code;
	}

}
