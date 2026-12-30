package io.opencelium.core.auth;

import java.util.Objects;

/// Each method of the path is open, and core ignores a bearer token there. The path of a request can hold a secret, so
/// no error may show it. Only the endpoint can refuse a caller before a large body is in memory, so nothing before it
/// may read the body.
public record OpenPath(String path) {

	public OpenPath {
		Objects.requireNonNull(path, "path");
	}

}
