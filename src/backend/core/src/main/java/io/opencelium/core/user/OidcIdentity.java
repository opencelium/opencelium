package io.opencelium.core.user;

public record OidcIdentity(String issuer, String subject, String email, boolean emailVerified) {

}
