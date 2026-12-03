package io.opencelium.core.config;

/**
 * The start of the path of each REST endpoint. Each controller builds its full paths from {@link #PREFIX}, and the
 * security rules, the redirect URIs and the log lines use those full paths, so a change of the prefix is 1 change here.
 */
public final class ApiPath {

	public static final String PREFIX = "/api";

	private ApiPath() {
	}

}
