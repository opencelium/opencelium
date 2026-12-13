package io.opencelium.core.authz;

import io.opencelium.core.config.DeploymentMode;

/**
 * The access control of core for a unit test of another feature, which cannot call its constructor: only Spring makes
 * the access control of core. The rule "tenant admin" of the access control is the rule of the deployment mode, and it
 * reads the login of the request from the security context, as for a request.
 */
public final class ResourceAccessFixture {

	private ResourceAccessFixture() {
	}

	/** @return the access control of the deployment mode */
	public static ResourceAccess of(DeploymentMode mode) {
		return new ResourceAccess(new TenantAdmin(mode));
	}

}
