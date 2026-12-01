package io.opencelium.core.secrets;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

/**
 * Makes the TOTP secret of a TOTP setup. The secret provider keeps each TOTP secret as a secret of its tenant.
 * <p>
 * The otpauth URI has the {@code otpauth://totp/} form that authenticator apps read, with the issuer as the prefix of
 * the label and as a parameter. It names no algorithm, no digits and no period: the defaults of the apps are the ones
 * of a TOTP code of OpenCelium, SHA-1, 6 digits and 30 seconds.
 */
public final class TotpSecrets {

	/** The issuer that an authenticator app shows next to the username. */
	private static final String ISSUER = "OpenCelium";

	/** 160 bits: the length that RFC 4226 recommends for the shared secret of HMAC-SHA1. */
	private static final int SECRET_BYTES = 20;

	private final SecretProvider secrets;

	private final SecureRandom random = new SecureRandom();

	TotpSecrets(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/**
	 * Makes a new random TOTP secret and keeps it as a secret of the owner.
	 *
	 * @param owner    the tenant of the OpenCelium user
	 * @param username the username of the OpenCelium user, for the otpauth URI
	 * @return the secret reference, the Base32 text and the otpauth URI of the new TOTP secret
	 */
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
	 * The secret parameter has no padding: the apps ignore it, and the key URI format asks to omit it. A name that a
	 * person chose, such as the username, is percent-encoded, so that no character of it ends the label or the query.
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
