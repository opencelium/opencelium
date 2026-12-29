package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/**
 * A delete of the sender can come while its request runs, and a new resource would then have an owner that does not
 * exist. So a deleted sender is refused here too; a changed role applies at the next refresh.
 */
final class Member {

	private final DeploymentMode deploymentMode;

	private final StoredSenders senders;

	Member(DeploymentMode deploymentMode, StoredSenders senders) {
		this.deploymentMode = deploymentMode;
		this.senders = senders;
	}

	public boolean check(Authentication authentication) {
		if (deploymentMode == DeploymentMode.SELF_HOST && authentication != null && authentication.isAuthenticated()
				&& senders.find(authentication.getName()).isEmpty()) {
			throw new UnknownSenderException();
		}
		return Roles.hasRole(authentication, Roles.MEMBER) || Roles.hasRole(authentication, Roles.ADMIN);
	}

}
