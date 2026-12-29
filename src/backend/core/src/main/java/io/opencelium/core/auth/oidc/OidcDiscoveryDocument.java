package io.opencelium.core.auth.oidc;

import java.net.URI;

record OidcDiscoveryDocument(String issuer, URI authorizationEndpoint, URI tokenEndpoint, URI jwksUri) {

}
