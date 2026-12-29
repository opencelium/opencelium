package io.opencelium.core.auth.session;

import org.springframework.security.oauth2.jwt.Jwt;

public record IssuedTokens(Jwt sessionJwt, Jwt refreshToken) {
}
