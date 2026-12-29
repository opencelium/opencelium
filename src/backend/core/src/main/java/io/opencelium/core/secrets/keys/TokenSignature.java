package io.opencelium.core.secrets.keys;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.function.Supplier;

import javax.crypto.SecretKey;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import org.springframework.modulith.NamedInterface;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

@NamedInterface(name = "token-signature", propagate = false)
public final class TokenSignature {

	private static final JWSAlgorithm ALGORITHM = JWSAlgorithm.HS256;

	private final Supplier<SigningKey> signingKey;

	private final Clock clock;

	/** Reads the key at each call and not here: the loader puts it into memory only after all beans exist. */
	TokenSignature(Supplier<SigningKey> signingKey, Clock clock) {
		this.signingKey = signingKey;
		this.clock = clock;
	}

	public JwtEncoder encoder(String type) {
		JOSEObjectType tokenType = new JOSEObjectType(type);
		return parameters -> {
			if (parameters.getJwsHeader() != null) {
				throw new JwtEncodingException("The encoder of the token type '" + type + "' writes the header itself.");
			}
			SigningKey key = signingKey.get();
			JWSHeader header = new JWSHeader.Builder(ALGORITHM).type(tokenType).keyID(keyId(key)).build();
			SignedJWT token = new SignedJWT(header, claimsOf(parameters.getClaims()));
			try {
				token.sign(new MACSigner(key.secretKey()));
			}
			catch (JOSEException ex) {
				throw new JwtEncodingException("Cannot sign a token of the type '" + type + "'.", ex);
			}
			return Jwt.withTokenValue(token.serialize()).headers(headers -> headers.putAll(header.toJSONObject()))
					.claims(claims -> claims.putAll(parameters.getClaims().getClaims())).build();
		};
	}

	public JwtDecoder decoder(String type, String issuer) {
		var processor = new DefaultJWTProcessor<SecurityContext>();
		processor.setJWSTypeVerifier(new DefaultJOSEObjectTypeVerifier<>(new JOSEObjectType(type)));
		processor.setJWSKeySelector((header, context) -> keyNamedBy(header));
		// The claims are checked below with the clock of core, not by the JWT library with the clock of the system.
		processor.setJWTClaimsSetVerifier((claims, context) -> {
		});
		var expiry = new JwtTimestampValidator(Duration.ZERO);
		expiry.setAllowEmptyExpiryClaim(false);
		expiry.setClock(clock);
		var decoder = new NimbusJwtDecoder(processor);
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(expiry, new JwtIssuerValidator(issuer)));
		return decoder;
	}

	private List<SecretKey> keyNamedBy(JWSHeader header) {
		SigningKey key = signingKey.get();
		if (!ALGORITHM.equals(header.getAlgorithm()) || !keyId(key).equals(header.getKeyID())) {
			return List.of();
		}
		return List.of(key.secretKey());
	}

	private static String keyId(SigningKey key) {
		return Integer.toString(key.version());
	}

	private static JWTClaimsSet claimsOf(JwtClaimsSet claims) {
		var builder = new JWTClaimsSet.Builder();
		claims.getClaims().forEach((name, value) -> builder.claim(name,
				value instanceof Instant instant ? Date.from(instant) : value));
		return builder.build();
	}

}
