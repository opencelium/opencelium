package io.opencelium.core.auth;

import java.util.Objects;

import org.springframework.http.HttpMethod;

/**
 * Nothing may read a parameter before the endpoint reads the parts: the first {@code getParameter} makes the servlet
 * container read the whole body into memory.
 */
public record UploadEndpoint(HttpMethod method, String path) {

	public UploadEndpoint {
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(path, "path");
	}

}
