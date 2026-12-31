package io.opencelium.core.secrets.signature;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.fixture.SignedBody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class CallSignaturesTest {

	private static final SecretReference REFERENCE = new SecretReference(TenantId.of("acme"), "s-1");

	private static final byte[] SIGNATURE_KEY = utf8(SignedBody.SIGNATURE_KEY);

	private static final byte[] BODY = SignedBody.HELLO.bytes();

	private static final byte[] SIGNATURE = bytesOf(SignedBody.HELLO.signature());

	private final SecretProvider secrets = mock(SecretProvider.class);

	private final CallSignatures signatures = new CallSignatures(secrets);

	private final List<byte[]> plaintexts = new ArrayList<>();

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctSignatures")
	void isCorrectGivesTrueWhenTheSignatureIsTheHmacSha256OfTheBody(String name, byte[] signatureKey, byte[] body,
			String signature) {
		keep(signatureKey);

		assertThat(signatures.isCorrect(REFERENCE, body, bytesOf(signature))).isTrue();
	}

	/// The 2 vectors of RFC 4231 are its test cases 2 and 6. A signature key can have more bytes than a block of SHA-256,
	/// which has 64.
	static Stream<Arguments> correctSignatures() {
		byte[] longerThanABlock = new byte[131];
		Arrays.fill(longerThanABlock, (byte) 0xaa);
		return Stream.of(arguments("the example of GitHub", SIGNATURE_KEY, BODY, SignedBody.HELLO.signature()),
				arguments("RFC 4231, a short key", utf8("Jefe"), utf8("what do ya want for nothing?"),
						"5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"),
				arguments("RFC 4231, a key that is longer than a block", longerThanABlock,
						utf8("Test Using Larger Than Block-Size Key - Hash Key First"),
						"60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54"),
				arguments("a body of 0 bytes", SIGNATURE_KEY, SignedBody.EMPTY.bytes(), SignedBody.EMPTY.signature()),
				arguments("a body that is not UTF-8", SIGNATURE_KEY, SignedBody.NOT_UTF_8.bytes(),
						SignedBody.NOT_UTF_8.signature()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectSignatures")
	void isCorrectGivesFalseWhenTheSignatureDoesNotAgreeWithTheBodyAndTheSignatureKey(String name, byte[] body,
			byte[] signature) {
		keep(SIGNATURE_KEY);

		assertThat(signatures.isCorrect(REFERENCE, body, signature)).isFalse();
	}

	static Stream<Arguments> incorrectSignatures() {
		return Stream.of(arguments("another body", utf8("Hello, World?"), SIGNATURE),
				arguments("a body of 0 bytes", new byte[0], SIGNATURE),
				arguments("another signature key", BODY, bytesOf(SignedBody.HELLO_WITH_ANOTHER_SIGNATURE_KEY)),
				arguments("another first bit", BODY, withAnotherBitIn(0)),
				arguments("another last bit", BODY, withAnotherBitIn(SIGNATURE.length - 1)),
				arguments("1 byte less", BODY, Arrays.copyOf(SIGNATURE, SIGNATURE.length - 1)),
				arguments("1 byte more", BODY, Arrays.copyOf(SIGNATURE, SIGNATURE.length + 1)),
				arguments("0 bytes", BODY, new byte[0]));
	}

	@Test
	void isCorrectZeroesTheSignatureKeyWhenTheSignatureIsCorrect() {
		keep(SIGNATURE_KEY);

		assertThat(signatures.isCorrect(REFERENCE, BODY, SIGNATURE)).isTrue();

		assertZeroedThePlaintexts();
	}

	@Test
	void isCorrectZeroesTheSignatureKeyWhenTheSignatureIsIncorrect() {
		keep(SIGNATURE_KEY);

		assertThat(signatures.isCorrect(REFERENCE, BODY, withAnotherBitIn(0))).isFalse();

		assertZeroedThePlaintexts();
	}

	@Test
	void isCorrectKeepsTheExceptionOfTheSecretStorageWhenTheDatabaseGivesNoAnswer() {
		given(secrets.read(REFERENCE)).willThrow(new DataAccessResourceFailureException("No answer."));

		assertThatExceptionOfType(DataAccessResourceFailureException.class)
			.isThrownBy(() -> signatures.isCorrect(REFERENCE, BODY, SIGNATURE));
	}

	private void assertZeroedThePlaintexts() {
		assertThat(plaintexts).as("the plaintexts that the secret storage gave").isNotEmpty()
			.allSatisfy(plaintext -> assertThat(plaintext).containsOnly(0));
	}

	/// The real secret storage also gives a new array at each read.
	private void keep(byte[] signatureKey) {
		given(secrets.read(REFERENCE)).willAnswer(_ -> {
			byte[] plaintext = signatureKey.clone();
			plaintexts.add(plaintext);
			return plaintext;
		});
	}

	private static byte[] withAnotherBitIn(int position) {
		byte[] changed = SIGNATURE.clone();
		changed[position] ^= 1;
		return changed;
	}

	private static byte[] bytesOf(String signature) {
		return HexFormat.of().parseHex(signature);
	}

	private static byte[] utf8(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

}
