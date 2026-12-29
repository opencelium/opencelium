package io.opencelium.core.tenant;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;

/** Must come right after the security filter chain, because it needs the login of the request. */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class TenantRequestFilter extends OncePerRequestFilter implements Ordered {

	private final TenantRunner tenantRunner;

	private final DeploymentMode mode;

	private final int order;

	TenantRequestFilter(TenantRunner tenantRunner, OpenCeliumProperties properties,
			SecurityFilterProperties securityFilter) {
		this.tenantRunner = tenantRunner;
		this.mode = properties.deploymentMode();
		this.order = securityFilter.getOrder() + 1;
	}

	@Override
	public int getOrder() {
		return order;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Optional<TenantId> tenant = switch (mode) {
			case SELF_HOST -> Optional.of(TenantId.SELF_HOST);
			case CLOUD -> TenantPrincipal.tenantOf(request.getUserPrincipal());
		};
		if (tenant.isEmpty()) {
			chain.doFilter(request, response);
			return;
		}
		// The tenant runner takes a task without checked exceptions; those of the chain leave the filter unchanged.
		var checked = new AtomicReference<Exception>();
		tenantRunner.run(tenant.get(), () -> {
			try {
				chain.doFilter(request, response);
			}
			catch (IOException | ServletException ex) {
				checked.set(ex);
			}
		});
		if (checked.get() instanceof IOException ex) {
			throw ex;
		}
		if (checked.get() instanceof ServletException ex) {
			throw ex;
		}
	}

}
