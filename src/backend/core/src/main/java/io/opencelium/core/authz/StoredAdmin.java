package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/** A lock and a removed role {@code ADMIN} must apply at once, before the next refresh of the session JWT. */
final class StoredAdmin {

	private final DeploymentMode deploymentMode;

	private final StoredSenders senders;

	StoredAdmin(DeploymentMode deploymentMode, StoredSenders senders) {
		this.deploymentMode = deploymentMode;
		this.senders = senders;
	}

	/**
	 * The lookup comes before the check of the role, so that each deleted sender gets the answer to an invalid token.
	 */
	boolean check(Authentication authentication) {
		if (deploymentMode != DeploymentMode.SELF_HOST || authentication == null || !authentication.isAuthenticated()) {
			return false;
		}
		StoredSender sender = senders.find(authentication.getName()).orElseThrow(UnknownSenderException::new);
		return Roles.hasRole(authentication, Roles.ADMIN) && !sender.locked() && sender.roles().contains(Roles.ADMIN);
	}

}
