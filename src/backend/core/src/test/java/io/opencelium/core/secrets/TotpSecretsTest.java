package io.opencelium.core.secrets;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.fixture.TotpFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A TOTP setup gets a new random TOTP secret, which the secret provider keeps as a secret of the tenant, and its 2
 * forms for an authenticator app: the Base32 text and the otpauth URI. The otpauth URI has the form that
 * authenticator apps read: {@code otpauth://totp/<label>?secret=<Base32 text>&issuer=OpenCelium}, where the label is
 * the username, with or without the prefix {@code OpenCelium:}. The secret provider of the test keeps a copy of each
 * plaintext in memory.
 */
class TotpSecretsTest {

	private static final TenantId OWNER = TenantId.SELF_HOST;

	private static final String ISSUER = "OpenCelium";

	/** RFC 4226, which RFC 6238 extends: the shared secret must have at least 128 bits. */
	private static final int MIN_SECRET_BYTES = 16;

	private final KeepingSecretProvider provider = new KeepingSecretProvider();

	private final TotpSecrets totpSecrets = new TotpSecrets(provider);

	@Test
	void createKeepsTheTotpSecretAsASecretOfTheOwnerWhenItMakesATotpSecret() {
		NewTotpSecret secret = totpSecrets.create(OWNER, "alice");

		assertThat(provider.kept).as("the secrets that the provider keeps").containsOnlyKeys(secret.reference());
		assertThat(secret.reference().owner()).isEqualTo(OWNER);
	}

	@Test
	void createGivesTheBase32TextOfTheKeptSecretWhenItMakesATotpSecret() {
		NewTotpSecret secret = totpSecrets.create(OWNER, "alice");

		assertThat(secret.text()).matches("[A-Z2-7]+=*");
		assertThat(TotpFixture.secretBytes(secret.text())).isEqualTo(provider.kept.get(secret.reference()));
	}

	@Test
	void createMakesASecretOfAtLeast128BitsWhenItMakesATotpSecret() {
		NewTotpSecret secret = totpSecrets.create(OWNER, "alice");

		assertThat(provider.kept.get(secret.reference())).hasSizeGreaterThanOrEqualTo(MIN_SECRET_BYTES);
	}

	@Test
	void createMakesAnotherSecretWhenItIsCalledAgain() {
		NewTotpSecret first = totpSecrets.create(OWNER, "alice");
		NewTotpSecret second = totpSecrets.create(OWNER, "alice");

		assertThat(second.reference()).isNotEqualTo(first.reference());
		assertThat(second.text()).isNotEqualTo(first.text());
		assertThat(provider.kept.get(second.reference())).isNotEqualTo(provider.kept.get(first.reference()));
	}

	@Test
	void createGivesTheOtpauthUriWithTheSecretTheUsernameAndTheIssuerWhenItMakesATotpSecret() {
		NewTotpSecret secret = totpSecrets.create(OWNER, "alice");

		URI uri = secret.otpauthUri();
		assertThat(uri.getScheme()).isEqualTo("otpauth");
		assertThat(uri.getHost()).isEqualTo("totp");
		assertThat(labelOf(uri)).isIn("alice", ISSUER + ":alice");
		Map<String, String> parameters = parametersOf(uri);
		assertThat(parameters).containsEntry("issuer", ISSUER).containsKey("secret");
		assertThat(TotpFixture.secretBytes(parameters.get("secret"))).as("the TOTP secret of the otpauth URI")
			.isEqualTo(provider.kept.get(secret.reference()));
	}

	@Test
	void createGivesNoCodeFormOtherThanSha1SixDigitsAnd30SecondsInTheOtpauthUri() {
		// A TOTP code has 6 digits, changes each 30 seconds and uses SHA-1; these are the defaults of an app.
		Map<String, String> parameters = parametersOf(totpSecrets.create(OWNER, "alice").otpauthUri());

		assertThat(parameters.getOrDefault("algorithm", "SHA1")).isEqualTo("SHA1");
		assertThat(parameters.getOrDefault("digits", "6")).isEqualTo("6");
		assertThat(parameters.getOrDefault("period", "30")).isEqualTo("30");
	}

	@Test
	void createEncodesTheUsernameInTheOtpauthUriWhenTheUsernameHasASpace() {
		NewTotpSecret secret = totpSecrets.create(OWNER, "Jane Doe");

		URI uri = secret.otpauthUri();
		assertThat(uri.toString()).doesNotContain(" ");
		assertThat(labelOf(uri)).isIn("Jane Doe", ISSUER + ":Jane Doe");
	}

	@Test
	void toStringHidesTheTotpSecretWhenANewTotpSecretIsWritten() {
		NewTotpSecret secret = totpSecrets.create(OWNER, "alice");

		assertThat(secret.toString()).doesNotContain(secret.text().replace("=", ""));
	}

	/** The label of the otpauth URI: its path without the first {@code /}, after the percent-decoding. */
	private static String labelOf(URI uri) {
		assertThat(uri.getPath()).as("the path of the otpauth URI").startsWith("/");
		return uri.getPath().substring(1);
	}

	/** The parameters of the query of the URI, each value after the percent-decoding. */
	private static Map<String, String> parametersOf(URI uri) {
		Map<String, String> parameters = new LinkedHashMap<>();
		assertThat(uri.getRawQuery()).as("the query of the otpauth URI").isNotBlank();
		for (String pair : uri.getRawQuery().split("&")) {
			int separator = pair.indexOf('=');
			assertThat(separator).as("the separator of the parameter %s", pair).isPositive();
			parameters.put(pair.substring(0, separator),
					URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8));
		}
		return parameters;
	}

	/** A secret provider that keeps a copy of each plaintext in memory: the caller zeroes its array after a store. */
	private static final class KeepingSecretProvider implements SecretProvider {

		private final Map<SecretReference, byte[]> kept = new LinkedHashMap<>();

		@Override
		public SecretReference store(TenantId owner, byte[] plaintext) {
			var reference = new SecretReference(owner, UUID.randomUUID().toString());
			kept.put(reference, plaintext.clone());
			return reference;
		}

		@Override
		public byte[] read(SecretReference reference) {
			byte[] plaintext = kept.get(reference);
			if (plaintext == null) {
				throw new IllegalStateException("The secret " + reference + " does not exist.");
			}
			return plaintext.clone();
		}

		@Override
		public void delete(SecretReference reference) {
			kept.remove(reference);
		}

	}

}
