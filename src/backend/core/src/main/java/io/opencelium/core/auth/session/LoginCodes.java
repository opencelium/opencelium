package io.opencelium.core.auth.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import io.opencelium.common.tenant.TenantId;

final class LoginCodes {

	static final String LOGIN_CODE_TYPE = "oc-login-code+jwt";

	static final String LOGIN_VERIFIER_HASH_CLAIM = "lvh";

	static final Duration LIFETIME = Duration.ofMinutes(1);

	private final JwtEncoder encoder;

	private final Clock clock;

	LoginCodes(JwtEncoder encoder, Clock clock) {
		this.encoder = encoder;
		this.clock = clock;
	}

	Jwt issue(String userId, TenantId tenantId, String sessionId, String codeId, String loginVerifierHash) {
		Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.issuer(SessionTokens.ISSUER)
			.subject(userId)
			.claim(SessionTokens.TENANT_ID_CLAIM, tenantId.value())
			.claim(SessionTokens.SESSION_ID_CLAIM, sessionId)
			.id(codeId)
			.claim(LOGIN_VERIFIER_HASH_CLAIM, loginVerifierHash)
			.issuedAt(now)
			.expiresAt(now.plus(LIFETIME))
			.build();
		return encoder.encode(JwtEncoderParameters.from(claims));
	}

}
