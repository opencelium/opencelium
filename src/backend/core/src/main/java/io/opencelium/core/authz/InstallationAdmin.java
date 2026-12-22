package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/**
 * The permission rule for the settings of the whole installation. In the self-host mode an OpenCelium user with the
 * role {@code ADMIN} passes it. In the cloud mode no OpenCelium user passes it, because a change would apply to each
 * tenant of the installation.
 * <p>
 * A setting can give the role {@code ADMIN} to a new login, for example with the role map of an LDAP directory. Thus an
 * admin that was deleted, was locked or lost its role after its login must not pass the rule until its session JWT
 * expires, and the rule reads the stored sender ({@link StoredAdmin}).
 */
public final class InstallationAdmin {

	private final StoredAdmin admin;

	/**
	 * @param deploymentMode the deployment mode of the installation
	 * @param senders        the stored lock state and roles of the sender of a request
	 */
	InstallationAdmin(DeploymentMode deploymentMode, StoredSenders senders) {
		this.admin = new StoredAdmin(deploymentMode, senders);
	}

	/**
	 * @return {@code true} when the login of the request passes the rule
	 * @throws UnknownSenderException when the mode is self-host, the login is authenticated, and the current tenant has
	 *                                no OpenCelium user with its user ID, whatever roles the session JWT holds
	 */
	public boolean check(Authentication authentication) {
		return admin.check(authentication);
	}

}
