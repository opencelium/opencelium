package io.opencelium.core.auth;

import java.util.Objects;

import org.springframework.http.HttpMethod;

/**
 * An endpoint that takes a multipart request. A feature with an upload declares a bean of this type for it. The security
 * filter chains refuse a multipart request to each other endpoint before anything reads it, because the servlet container
 * keeps a whole multipart body in memory. The endpoint must not let anything read a parameter of the request before it
 * reads the parts itself.
 *
 * @param method the HTTP method of the endpoint; the same path takes no multipart request with another method
 * @param path   the path of the endpoint, in the form of a request mapping
 */
public record UploadEndpoint(HttpMethod method, String path) {

	public UploadEndpoint {
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(path, "path");
	}

}
