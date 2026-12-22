package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/**
 * The check of the sender that the rules {@link InstallationAdmin} and {@link StoredTenantAdmin} have in common: the
 * session JWT has the role {@code ADMIN}, and the database of the current tenant still holds the sender as an OpenCelium
 * user that is not locked and that has the role {@code ADMIN}. Thus a lock and a removed role {@code ADMIN} apply at
 * once, before the next refresh. A role {@code ADMIN} that the sender got after its login applies at the next refresh,
 * as each other change of a role.
 * <p>
 * In the self-host mode the check reads the stored sender for each authenticated login, whatever roles its session JWT
 * holds, so that each sender that the database does not hold any more gets the answer to a request without a valid
 * token. In the cloud mode nobody passes the check, and it reads nothing.
 */
final class StoredAdmin {

	private final DeploymentMode deploymentMode;

	private final StoredSenders senders;

	/**
	 * @param deploymentMode the deployment mode of the installation
	 * @param senders        the stored lock state and roles of the sender of a request
	 */
	StoredAdmin(DeploymentMode deploymentMode, StoredSenders senders) {
		this.deploymentMode = deploymentMode;
		this.senders = senders;
	}

	/**
	 * @return {@code true} when the login of the request passes the check
	 * @throws UnknownSenderException when the mode is self-host, the login is authenticated, and the current tenant has
	 *                                no OpenCelium user with its user ID, whatever roles the session JWT holds
	 */
	boolean check(Authentication authentication) {
		if (deploymentMode != DeploymentMode.SELF_HOST || authentication == null || !authentication.isAuthenticated()) {
			return false;
		}
		StoredSender sender = senders.find(authentication.getName()).orElseThrow(UnknownSenderException::new);
		return Roles.hasRole(authentication, Roles.ADMIN) && !sender.locked() && sender.roles().contains(Roles.ADMIN);
	}

}
