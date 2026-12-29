package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/**
 * In the cloud mode nobody passes, because a change would apply to each tenant. The rule reads the stored sender: an
 * admin that lost the role {@code ADMIN} must not pass until its session JWT expires.
 */
public final class InstallationAdmin {

	private final StoredAdmin admin;

	InstallationAdmin(DeploymentMode deploymentMode, StoredSenders senders) {
		this.admin = new StoredAdmin(deploymentMode, senders);
	}

	public boolean check(Authentication authentication) {
		return admin.check(authentication);
	}

}
