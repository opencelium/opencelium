package io.opencelium.core.auth.session;

import org.springframework.security.oauth2.jwt.Jwt;

/** The 2 tokens that core issues for a session, at a login, at the exchange of a login code, and at each refresh. */
public record IssuedTokens(Jwt sessionJwt, Jwt refreshToken) {
}
