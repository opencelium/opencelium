package io.opencelium.core.authz;

import org.springframework.security.core.Authentication;

import io.opencelium.core.config.DeploymentMode;

/**
 * The permission rule "tenant admin": it gives an admin of the tenant the access level admin on each resource with an
 * ACL of the current tenant, so that the resources of an OpenCelium user who leaves stay available. In the self-host
 * mode an OpenCelium user with the role {@code ADMIN} passes it. In the cloud mode no OpenCelium user passes it. The
 * rule gives no access to the data of the installation, so it is not {@link InstallationAdmin}.
 */
public final class TenantAdmin {

	private final DeploymentMode deploymentMode;

	public TenantAdmin(DeploymentMode deploymentMode) {
		this.deploymentMode = deploymentMode;
	}

	/** @return {@code true} when the login of the request passes the rule */
	public boolean check(Authentication authentication) {
		return deploymentMode == DeploymentMode.SELF_HOST && Roles.hasRole(authentication, Roles.ADMIN);
	}

}
