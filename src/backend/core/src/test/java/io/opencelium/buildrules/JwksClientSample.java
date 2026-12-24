package io.opencelium.buildrules;

import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Breaks the rule for the HTTP clients: the JWT decoder makes a client of its own for the public keys. */
class JwksClientSample {

	JwtDecoder decoder(String address) {
		return NimbusJwtDecoder.withJwkSetUri(address).build();
	}

}
