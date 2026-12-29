package io.opencelium.core.auth;

import java.util.Objects;

import org.springframework.http.HttpMethod;

/**
 * Core ignores a bearer token at an open endpoint, and refuses a body above {@value AuthError#MAX_BODY_BYTES} bytes.
 */
public record OpenEndpoint(HttpMethod method, String path) {

	public OpenEndpoint {
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(path, "path");
	}

}
