package io.opencelium.core.authz;

import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/**
 * The roles of an OpenCelium user, the authority that the authentication gives Spring Security for each role, and the
 * check whether a login has a role. The access control owns them, so the access control depends on no feature, and the
 * users and the authentication read the roles from here.
 */
public final class Roles {

	/** The role of an admin of the installation. */
	public static final String ADMIN = "ADMIN";

	/** The role of an OpenCelium user who makes invokers, connectors and workflows. */
	public static final String MEMBER = "MEMBER";

	/** Each role that core has, as a fixed list: no API adds a role. */
	public static final Set<String> ALL = Set.of(ADMIN, MEMBER);

	/** The prefix of the authority of a role, as the role checks of Spring Security expect it. */
	private static final String AUTHORITY_PREFIX = "ROLE_";

	private Roles() {
	}

	/** The authority that a login with the role has, for example {@code ROLE_ADMIN} for {@link #ADMIN}. */
	public static String authorityOf(String role) {
		return AUTHORITY_PREFIX + role;
	}

	/**
	 * @param authentication the login of a request; can be {@code null} for a request without a login
	 * @param role           the role to look for
	 * @return {@code true} when the login is authenticated and has the authority of the role
	 */
	static boolean hasRole(Authentication authentication, String role) {
		String authority = authorityOf(role);
		return authentication != null && authentication.isAuthenticated() && authentication.getAuthorities()
			.stream()
			.map(GrantedAuthority::getAuthority)
			.anyMatch(authority::equals);
	}

}
