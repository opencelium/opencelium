package io.opencelium.core.authz;

import java.nio.file.Path;
import java.util.Optional;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;

/**
 * The access control of core for a unit test, also of another feature, which cannot call its constructor: only Spring
 * makes the access control of core. The rule "tenant admin" of the access control is the rule of the deployment mode,
 * and it reads the login of the request from the security context, as for a request. The test gives the stored senders,
 * as the database of the current tenant holds them.
 */
public final class ResourceAccessFixture {

	private ResourceAccessFixture() {
	}

	/**
	 * @param mode    the deployment mode of the installation
	 * @param senders the stored lock state and roles of the sender of a request; empty for a deleted sender
	 * @return the access control of the deployment mode
	 */
	public static ResourceAccess of(DeploymentMode mode, StoredSenders senders) {
		return new ResourceAccess(new TenantAdmin(mode), new StoredTenantAdmin(mode, senders),
				new OpenCeliumProperties(mode, Path.of("data"), Optional.empty()), senders);
	}

}
