package io.opencelium.core.authz;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import io.opencelium.core.config.DeploymentMode;

/**
 * The permission rule "tenant admin" with the stored sender, for the management of the OpenCelium users of a tenant.
 * The login of the request must pass the rule {@link TenantAdmin} with the roles of its session JWT, and the database
 * of the current tenant must still hold the sender as an OpenCelium user that is not locked and that has the role
 * {@code ADMIN}. Thus a lock and a removed role {@code ADMIN} apply to these requests at once, before the next refresh.
 * A role {@code ADMIN} that the sender got after its login applies at the next refresh, as each other change of a role.
 * <p>
 * In the self-host mode the rule reads the stored sender for each authenticated login, whatever roles its session JWT
 * holds, so that each sender that the database does not hold any more gets the answer to a request without a valid
 * token. In the cloud mode nobody passes the rule, and the rule reads nothing.
 */
public final class StoredTenantAdmin {

	private final DeploymentMode deploymentMode;

	private final TenantAdmin tenantAdmin;

	private final StoredSenders senders;

	/**
	 * @param deploymentMode the deployment mode of the installation
	 * @param senders        the stored lock state and roles of the sender of a request
	 */
	StoredTenantAdmin(DeploymentMode deploymentMode, StoredSenders senders) {
		this.deploymentMode = deploymentMode;
		this.tenantAdmin = new TenantAdmin(deploymentMode);
		this.senders = senders;
	}

	/**
	 * @return {@code true} when the login of the request passes the rule
	 * @throws UnknownSenderException when the mode is self-host, the login is authenticated, and the current tenant has
	 *                                no OpenCelium user with its user ID, whatever roles the session JWT holds
	 */
	public boolean check(Authentication authentication) {
		if (deploymentMode != DeploymentMode.SELF_HOST || authentication == null || !authentication.isAuthenticated()) {
			return false;
		}
		StoredSender sender = senders.find(authentication.getName()).orElseThrow(UnknownSenderException::new);
		return tenantAdmin.check(authentication) && !sender.locked() && sender.roles().contains(Roles.ADMIN);
	}

	/**
	 * Asks the rule a second time for the login of the current request, from the security context of Spring Security,
	 * after the method security let the request pass. A service asks here after a write that another request of this
	 * rule reads, for example the delete mark on the user document of an OpenCelium user: each of 2 such requests at the
	 * same time writes before it reads, so at most 1 of them passes.
	 *
	 * @throws UnknownSenderException when the mode is self-host, the current request has an authenticated login, and
	 *                                the current tenant has no OpenCelium user with its user ID any more
	 * @throws org.springframework.security.access.AccessDeniedException when the login of the current request does not
	 *                                pass the rule for another reason, for example because the stored sender is locked
	 *                                now, or because the request has no login
	 */
	public void require() {
		if (!check(SecurityContextHolder.getContext().getAuthentication())) {
			throw new AccessDeniedException("The login of the request does not pass the rule tenant admin with the stored"
					+ " sender.");
		}
	}

}
