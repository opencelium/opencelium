package io.opencelium.core.auth.session;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The tokens of a session and their expiry, in UTC.")
public record TokenResponse(
		@Schema(description = "The session JWT, the bearer token of each endpoint with a session JWT.")
		String sessionJwt,
		@Schema(description = "The expiry of the session JWT.") Instant sessionJwtExpiresAt,
		@Schema(description = "The refresh token, the bearer token of the refresh and of the logout.")
		String refreshToken,
		@Schema(description = "The expiry of the refresh token.") Instant refreshTokenExpiresAt) {

	public static TokenResponse of(IssuedTokens tokens) {
		return new TokenResponse(tokens.sessionJwt().getTokenValue(), tokens.sessionJwt().getExpiresAt(),
				tokens.refreshToken().getTokenValue(), tokens.refreshToken().getExpiresAt());
	}

	/** Spring writes the body of a response to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TokenResponse[sessionJwt=****, sessionJwtExpiresAt=" + sessionJwtExpiresAt + ", refreshToken=****,"
				+ " refreshTokenExpiresAt=" + refreshTokenExpiresAt + "]";
	}

}
