package io.opencelium.execution.testsupport.fixture;

import static java.nio.charset.StandardCharsets.UTF_8;

/// A public key of a core, and its message as a worker finds it on the broker: only the JSON text counts. The keys are the 2
/// first ones of RFC 8032, section 7.1, in their X.509 form. The IDs come from the program `shasum`.
public enum TestCoreKey {

	FIRST("MCowBQYDK2VwAyEA11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=",
			"06e3fd8fda29bb60ab59557de61edb0aecdb231134be30e75b455f8e1b792fa9"),

	OTHER("MCowBQYDK2VwAyEAPUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=",
			"deb2ded39dc26fce0e6085b6fc34bf6b5941913bbfe2ea614113cff9e004c170");

	private final String publicKey;

	private final String id;

	TestCoreKey(String publicKey, String id) {
		this.publicKey = publicKey;
		this.id = id;
	}

	public String id() {
		return id;
	}

	public byte[] message() {
		return messageWith(1, publicKey);
	}

	public byte[] messageWithFormat(int format) {
		return messageWith(format, publicKey);
	}

	public static byte[] messageWith(int format, String publicKey) {
		return "{\"format\": %d, \"publicKey\": \"%s\"}".formatted(format, publicKey).getBytes(UTF_8);
	}

}
