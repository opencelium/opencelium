package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/**
 * The permission rule "member": it permits the make of a resource, for example an invoker or a connector. An
 * OpenCelium user with the role {@code MEMBER} or the role {@code ADMIN} passes it, in the self-host mode and in the
 * cloud mode. An OpenCelium user without a role makes no resource: it uses only the resources that it owns and the
 * resources that an ACL entry gives to it.
 */
final class Member {

	private final DeploymentMode deploymentMode;

	private final StoredSenders senders;

	Member() {
		this(null, null);
	}

	/**
	 * @param deploymentMode the deployment mode of the installation
	 * @param senders        the stored state of the sender of a request
	 */
	Member(DeploymentMode deploymentMode, StoredSenders senders) {
		this.deploymentMode = deploymentMode;
		this.senders = senders;
	}

	/** @return {@code true} when the login of the request passes the rule */
	public boolean check(Authentication authentication) {
		return Roles.hasRole(authentication, Roles.MEMBER) || Roles.hasRole(authentication, Roles.ADMIN);
	}

}
