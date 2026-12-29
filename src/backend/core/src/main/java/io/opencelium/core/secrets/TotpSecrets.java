package io.opencelium.core.secrets;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

public final class TotpSecrets {

	private static final String ISSUER = "OpenCelium";

	/** 160 bits: the length that RFC 4226 recommends for the shared secret of HMAC-SHA1. */
	private static final int SECRET_BYTES = 20;

	private final SecretProvider secrets;

	private final SecureRandom random = new SecureRandom();

	TotpSecrets(SecretProvider secrets) {
		this.secrets = secrets;
	}

	public NewTotpSecret create(TenantId owner, String username) {
		byte[] secret = new byte[SECRET_BYTES];
		random.nextBytes(secret);
		try {
			SecretReference reference = secrets.store(owner, secret);
			String text = Base32.encode(secret);
			return new NewTotpSecret(reference, text, otpauthUri(username, text));
		}
		finally {
			Arrays.fill(secret, (byte) 0);
		}
	}

	/**
	 * Without the algorithm, the digits and the period: the values of {@link TotpCodes} are the defaults of the
	 * authenticator apps. With other values there, the URI must name them.
	 */
	private static URI otpauthUri(String username, String text) {
		String issuer = encode(ISSUER);
		return URI.create("otpauth://totp/" + issuer + ":" + encode(username) + "?secret=" + text.replace("=", "")
				+ "&issuer=" + issuer);
	}

	/** A space becomes {@code %20}: the {@code +} that the encoder writes for it is a plus sign in a path. */
	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

}
