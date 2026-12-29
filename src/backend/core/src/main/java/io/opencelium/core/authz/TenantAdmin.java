package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

public final class TenantAdmin {

	private final DeploymentMode deploymentMode;

	public TenantAdmin(DeploymentMode deploymentMode) {
		this.deploymentMode = deploymentMode;
	}

	public boolean check(Authentication authentication) {
		return deploymentMode == DeploymentMode.SELF_HOST && Roles.hasRole(authentication, Roles.ADMIN);
	}

}
