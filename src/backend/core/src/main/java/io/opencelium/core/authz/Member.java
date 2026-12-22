package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/**
 * The permission rule "member": it permits the make of a resource, for example an invoker or a connector. An
 * OpenCelium user with the role {@code MEMBER} or the role {@code ADMIN} passes it, in the self-host mode and in the
 * cloud mode. An OpenCelium user without a role makes no resource: it uses only the resources that it owns and the
 * resources that an ACL entry gives to it.
 * <p>
 * A session JWT stays valid after the delete of its OpenCelium user, and a resource that it makes then has an owner that
 * does not exist. Thus, in the self-host mode, the rule reads the stored sender for each authenticated login, whatever
 * roles its session JWT holds, and a sender that the database does not hold any more gets the answer to a request
 * without a valid token. The rule uses nothing else of the stored sender: the roles are those of the session JWT, so a
 * lock and a change of the roles apply at the next refresh. In the cloud mode core deletes no OpenCelium user, and the
 * rule reads nothing.
 */
final class Member {

	private final DeploymentMode deploymentMode;

	private final StoredSenders senders;

	/**
	 * @param deploymentMode the deployment mode of the installation
	 * @param senders        the stored senders of the current tenant, which hold no deleted OpenCelium user
	 */
	Member(DeploymentMode deploymentMode, StoredSenders senders) {
		this.deploymentMode = deploymentMode;
		this.senders = senders;
	}

	/**
	 * @return {@code true} when the login of the request passes the rule
	 * @throws UnknownSenderException when the mode is self-host, the login is authenticated, and the current tenant has
	 *                                no OpenCelium user with its user ID, whatever roles the session JWT holds
	 */
	public boolean check(Authentication authentication) {
		if (deploymentMode == DeploymentMode.SELF_HOST && authentication != null && authentication.isAuthenticated()
				&& senders.find(authentication.getName()).isEmpty()) {
			throw new UnknownSenderException();
		}
		return Roles.hasRole(authentication, Roles.MEMBER) || Roles.hasRole(authentication, Roles.ADMIN);
	}

}
