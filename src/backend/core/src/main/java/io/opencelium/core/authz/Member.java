package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

/**
 * The permission rule "member": it permits the make of a resource, for example an invoker or a connector. An
 * OpenCelium user with the role {@code MEMBER} or the role {@code ADMIN} passes it, in the self-host mode and in the
 * cloud mode. An OpenCelium user without a role makes no resource: it uses only the resources that it owns and the
 * resources that an ACL entry gives to it.
 */
final class Member {

	/** @return {@code true} when the login of the request passes the rule */
	public boolean check(Authentication authentication) {
		return Roles.hasRole(authentication, Roles.MEMBER) || Roles.hasRole(authentication, Roles.ADMIN);
	}

}
