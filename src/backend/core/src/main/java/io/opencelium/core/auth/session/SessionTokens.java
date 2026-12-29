package io.opencelium.core.auth.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.Roles;

final class SessionTokens {

	static final String ISSUER = "opencelium";

	/**
	 * The 3 token types have the same signing key and the same issuer, so the header {@code typ} must keep them apart:
	 * a login code has each claim that a refresh token needs.
	 */
	static final String SESSION_JWT_TYPE = "oc-session+jwt";

	static final String REFRESH_TOKEN_TYPE = "oc-refresh+jwt";

	static final Duration SESSION_JWT_LIFETIME = Duration.ofMinutes(15);

	static final Duration REFRESH_TOKEN_LIFETIME = Duration.ofHours(5);

	static final String TENANT_ID_CLAIM = "tid";

	static final String SESSION_ID_CLAIM = "sid";

	static final String ROLES_CLAIM = "roles";

	private final JwtEncoder sessionJwtEncoder;

	private final JwtEncoder refreshTokenEncoder;

	private final Clock clock;

	SessionTokens(JwtEncoder sessionJwtEncoder, JwtEncoder refreshTokenEncoder, Clock clock) {
		this.sessionJwtEncoder = sessionJwtEncoder;
		this.refreshTokenEncoder = refreshTokenEncoder;
		this.clock = clock;
	}

	IssuedTokens issue(UserPrincipal principal, String tokenId, Instant sessionEnd) {
		return new IssuedTokens(issueSessionJwt(principal, sessionEnd),
				issueRefreshToken(principal, tokenId, sessionEnd));
	}

	Jwt issueSessionJwt(UserPrincipal principal, Instant sessionEnd) {
		Instant now = now();
		JwtClaimsSet claims = claimsOf(principal, now, expiry(now, SESSION_JWT_LIFETIME, sessionEnd))
				.claim(ROLES_CLAIM, List.copyOf(new TreeSet<>(principal.roles()))).build();
		return sessionJwtEncoder.encode(JwtEncoderParameters.from(claims));
	}

	private Jwt issueRefreshToken(UserPrincipal principal, String tokenId, Instant sessionEnd) {
		Instant now = now();
		JwtClaimsSet claims = claimsOf(principal, now, expiry(now, REFRESH_TOKEN_LIFETIME, sessionEnd)).id(tokenId)
				.build();
		return refreshTokenEncoder.encode(JwtEncoderParameters.from(claims));
	}

	static UsernamePasswordAuthenticationToken authenticationOf(Jwt sessionJwt) {
		List<String> roles = sessionJwt.getClaimAsStringList(ROLES_CLAIM);
		if (roles == null) {
			throw new InvalidBearerTokenException("The session JWT lacks a claim.");
		}
		return UsernamePasswordAuthenticationToken.authenticated(principalOf(sessionJwt, Set.copyOf(roles)), null,
				authoritiesOf(roles));
	}

	private static List<GrantedAuthority> authoritiesOf(List<String> roles) {
		return new TreeSet<>(roles).stream()
			.<GrantedAuthority>map(role -> new SimpleGrantedAuthority(Roles.authorityOf(role)))
			.toList();
	}

	static UsernamePasswordAuthenticationToken authenticationOfRefreshToken(Jwt refreshToken) {
		if (refreshToken.getId() == null) {
			throw new InvalidBearerTokenException("The refresh token lacks a claim.");
		}
		return UsernamePasswordAuthenticationToken.authenticated(principalOf(refreshToken, Set.of()), refreshToken,
				List.of());
	}

	static UsernamePasswordAuthenticationToken authenticationOfLoginCode(Jwt loginCode) {
		if (loginCode.getId() == null || loginCode.getClaimAsString(LoginCodes.LOGIN_VERIFIER_HASH_CLAIM) == null) {
			throw new InvalidBearerTokenException("The login code lacks a claim.");
		}
		return UsernamePasswordAuthenticationToken.authenticated(principalOf(loginCode, Set.of()), loginCode,
				List.of());
	}

	private static UserPrincipal principalOf(Jwt token, Set<String> roles) {
		String userId = token.getSubject();
		String tenantId = token.getClaimAsString(TENANT_ID_CLAIM);
		String sessionId = token.getClaimAsString(SESSION_ID_CLAIM);
		if (userId == null || tenantId == null || sessionId == null) {
			throw new InvalidBearerTokenException("The token lacks a claim.");
		}
		try {
			return new UserPrincipal(userId, TenantId.of(tenantId), sessionId, roles);
		}
		catch (IllegalArgumentException ex) {
			throw new InvalidBearerTokenException("The token names no valid tenant.", ex);
		}
	}

	private static JwtClaimsSet.Builder claimsOf(UserPrincipal principal, Instant issuedAt, Instant expiresAt) {
		return JwtClaimsSet.builder().issuer(ISSUER).subject(principal.userId())
				.claim(TENANT_ID_CLAIM, principal.tenantId().value()).claim(SESSION_ID_CLAIM, principal.sessionId())
				.issuedAt(issuedAt).expiresAt(expiresAt);
	}

	private static Instant expiry(Instant now, Duration lifetime, Instant sessionEnd) {
		Instant expiresAt = now.plus(lifetime);
		Instant end = sessionEnd.truncatedTo(ChronoUnit.SECONDS);
		return end.isBefore(expiresAt) ? end : expiresAt;
	}

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.SECONDS);
	}

}
