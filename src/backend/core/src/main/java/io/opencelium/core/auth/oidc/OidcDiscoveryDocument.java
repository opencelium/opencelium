package io.opencelium.core.auth.oidc;

import java.net.URI;

/** The OIDC discovery document of an IdP: the parts that core uses. */
record OidcDiscoveryDocument(String issuer, URI authorizationEndpoint, URI tokenEndpoint, URI jwksUri) {

}
