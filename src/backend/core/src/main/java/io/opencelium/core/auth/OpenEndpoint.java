package io.opencelium.core.auth;

import java.util.Objects;

import org.springframework.http.HttpMethod;

/**
 * An endpoint that needs no session JWT: an endpoint of a login, whose caller has no session yet, and a path of the
 * API documentation when it is on. Each part of the authentication declares a bean of this type for each such endpoint
 * of its own, and the main security filter chain opens exactly the endpoints of these beans. An endpoint without a bean
 * stays closed.
 */
public record OpenEndpoint(HttpMethod method, String path) {

	public OpenEndpoint {
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(path, "path");
	}

}
