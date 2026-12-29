package io.opencelium.core.authz;

import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

public final class Roles {

	public static final String ADMIN = "ADMIN";

	public static final String MEMBER = "MEMBER";

	public static final Set<String> ALL = Set.of(ADMIN, MEMBER);

	private static final String AUTHORITY_PREFIX = "ROLE_";

	private Roles() {
	}

	public static String authorityOf(String role) {
		return AUTHORITY_PREFIX + role;
	}

	static boolean hasRole(Authentication authentication, String role) {
		String authority = authorityOf(role);
		return authentication != null && authentication.isAuthenticated() && authentication.getAuthorities()
			.stream()
			.map(GrantedAuthority::getAuthority)
			.anyMatch(authority::equals);
	}

}
