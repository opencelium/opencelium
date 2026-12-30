package io.opencelium.core.testsupport.fixture;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import org.jspecify.annotations.Nullable;

/// The bodies of signed calls. [#SIGNATURE_KEY], [#HELLO] and its signature are the published example of GitHub. The other
/// signatures come from `openssl dgst -sha256 -hmac`, because a test must not calculate a signature as core does.
public enum SignedBody {

	HELLO("Hello, World!".getBytes(StandardCharsets.UTF_8), "text/plain",
			"757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17"),

	EMPTY(new byte[0], null, "66a0c074deaa0f489ead6537e0d32f9a344b90bbeda705b6ed45ecd3b413fb40"),

	JSON("{ \"action\": \"opened\", \"issue\": { \"number\": 4711, \"title\": \"Größe\" } }\n"
		.getBytes(StandardCharsets.UTF_8), "application/json",
			"af71e8ce80e40d2dfd611cf84e5ec9e4586231e5a1fd6e0527b0e7685f4d256c"),

	JSON_IN_ISO_8859_1("{ \"title\": \"Größe\" }".getBytes(StandardCharsets.ISO_8859_1),
			"application/json;charset=ISO-8859-1", "7b7897b7a11231c2cd9e3f26904bb8c7bce7d4dc874aa30c2eb4738a65c5582c"),

	/// A change of these bytes into a text and back gives other bytes.
	NOT_UTF_8(HexFormat.of().parseHex("fffe0080c328"), "text/plain",
			"12f07a10349618b27923d8f9c7ec687579d2d1602df4202872450c326d18fd56"),

	FORM("ticket=4711&text=a%20b+c".getBytes(StandardCharsets.UTF_8), "application/x-www-form-urlencoded",
			"d8f4d7e4bc5a54b015a6135d26f29d4684b2ce57e88d8c3fcc0e8a11eefbcd27"),

	ONE_MEGABYTE("x".repeat(1_048_576).getBytes(StandardCharsets.UTF_8), "text/plain",
			"5a25e88501f97a9bb5aa86e6ee6bf88f8eb9b791a7ec666885ad750085d6ac8a"),

	ONE_BYTE_ABOVE_ONE_MEGABYTE("x".repeat(1_048_577).getBytes(StandardCharsets.UTF_8), "text/plain",
			"137d50cb865cca53d35127fc77675ee61aa53514caa71caa1537a80bd8c57634");

	public static final String SIGNATURE_KEY = "It's a Secret to Everybody";

	public static final String ANOTHER_SIGNATURE_KEY = "another-signature-key-of-a-test";

	public static final String SIGNATURE_KEY_WITH_UMLAUTS = "Schlüssel für die Größe";

	public static final String HELLO_AS_BASE64 = "dXEH6g6yUJ/CESIczphLijdXC211hsIsRvQ3nIsEPhc=";

	public static final String HELLO_WITH_ANOTHER_SIGNATURE_KEY =
			"910ad09e2ffaf75e45a1c9b5d622bed19900e888fc8a101a2e3b9d785e3b27c3";

	public static final String HELLO_WITH_UMLAUTS_IN_THE_SIGNATURE_KEY =
			"b7660df23617c2124a2e1c63b7bcdde668a9924f7c4fcfdf56cf07db773da900";

	private final byte[] bytes;

	private final @Nullable String mediaType;

	private final String signature;

	SignedBody(byte[] bytes, @Nullable String mediaType, String signature) {
		this.bytes = bytes;
		this.mediaType = mediaType;
		this.signature = signature;
	}

	public byte[] bytes() {
		return bytes.clone();
	}

	/// Null when the call has no body.
	public @Nullable String mediaType() {
		return mediaType;
	}

	/// With [#SIGNATURE_KEY], in the encoding `hex` and without a prefix.
	public String signature() {
		return signature;
	}

}
