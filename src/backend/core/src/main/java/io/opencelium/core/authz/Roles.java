package io.opencelium.core.authz;

import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/**
 * The access control owns the roles, so it depends on no feature, and the users and the authentication read the roles
 * from here.
 */
public final class Roles {

	public static final String ADMIN = "ADMIN";

	/** The role of an OpenCelium user who makes invokers, connectors and workflows. */
	public static final String MEMBER = "MEMBER";

	/** Each role that core has, as a fixed list: no API adds a role. */
	public static final Set<String> ALL = Set.of(ADMIN, MEMBER);

	/** The prefix of the authority of a role, as the role checks of Spring Security expect it. */
	private static final String AUTHORITY_PREFIX = "ROLE_";

	private Roles() {
	}

	public static String authorityOf(String role) {
		return AUTHORITY_PREFIX + role;
	}

	/** @param authentication {@code null} for a request without a login */
	static boolean hasRole(Authentication authentication, String role) {
		String authority = authorityOf(role);
		return authentication != null && authentication.isAuthenticated() && authentication.getAuthorities()
			.stream()
			.map(GrantedAuthority::getAuthority)
			.anyMatch(authority::equals);
	}

}
