package io.opencelium.core.authz;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import io.opencelium.core.config.DeploymentMode;

/**
 * The permission rule "tenant admin" with the stored sender, for the management of the OpenCelium users of a tenant,
 * for the tenant settings, and for the ACL entries of a resource and a change that needs a confirmed sender
 * ({@link ResourceAccess}). The session JWT of the request must have the role {@code ADMIN}, the condition of the rule
 * {@link TenantAdmin}, and the database of the current tenant must still hold the sender as an admin that is not locked
 * ({@link StoredAdmin} examines the 2 conditions). Thus a delete, a lock and a removed role {@code ADMIN} apply to these
 * requests at once, before the next refresh. In the cloud mode nobody passes the rule, and the rule reads nothing.
 */
public final class StoredTenantAdmin {

	private final StoredAdmin admin;

	/**
	 * @param deploymentMode the deployment mode of the installation
	 * @param senders        the stored lock state and roles of the sender of a request
	 */
	StoredTenantAdmin(DeploymentMode deploymentMode, StoredSenders senders) {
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

	/**
	 * Asks the rule a second time for the login of the current request, from the security context of Spring Security,
	 * after the method security let the request pass. A service asks here directly before a write that stays after the
	 * session JWT expires, for example the make of an OpenCelium user: the body of the request can arrive a long time
	 * after the method security ran. A service also asks here after a write that another request of this rule reads, for
	 * example the delete mark on the user document of an OpenCelium user: each of 2 such requests at the same time writes
	 * before it reads, so at most 1 of them passes.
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
