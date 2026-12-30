package io.opencelium.core.auth.session;

import java.util.function.Supplier;

import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantRunner;

/// A session JWT stays valid after a lock or a delete of its OpenCelium user, so each request reads the stored user.
@Component
final class ActiveUserCheck implements AuthorizationManager<RequestAuthorizationContext> {

	private final TenantRunner tenantRunner;

	private final ResourceAccess access;

	ActiveUserCheck(TenantRunner tenantRunner, ResourceAccess access) {
		this.tenantRunner = tenantRunner;
		this.access = access;
	}

	@Override
	public AuthorizationResult authorize(Supplier<? extends Authentication> login, RequestAuthorizationContext request) {
		Authentication found = login.get();
		if (found == null || !found.isAuthenticated() || !(found.getPrincipal() instanceof UserPrincipal user)) {
			return new AuthorizationDecision(false);
		}
		// The filter that binds the tenant of the request comes only after the security filter chain.
		tenantRunner.run(user.tenantId(), () -> access.requireUnlockedSender(user.userId()));
		return new AuthorizationDecision(true);
	}

}
