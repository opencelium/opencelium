package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/**
 * A session JWT stays valid after the delete of its OpenCelium user, and a new resource would then have an owner that
 * does not exist. So a deleted sender is refused; a lock and a changed role apply at the next refresh.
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
