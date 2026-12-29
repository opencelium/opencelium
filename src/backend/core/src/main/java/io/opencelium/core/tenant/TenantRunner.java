package io.opencelium.core.tenant;

import java.util.Objects;
import java.util.Optional;

import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;

@Component
public final class TenantRunner {

	/** The default log pattern uses this key. */
	public static final String MDC_KEY = "tenant";

	private final DeploymentMode mode;

	TenantRunner(OpenCeliumProperties properties) {
		this.mode = properties.deploymentMode();
	}

	public void run(TenantId tenant, Runnable task) {
		Objects.requireNonNull(tenant, "tenant");
		Objects.requireNonNull(task, "task");
		checkPermittedInThisMode(tenant);
		if (CurrentTenant.BOUND.isBound() && !CurrentTenant.BOUND.get().equals(tenant)) {
			throw new IllegalStateException("Cannot run a task for the tenant '" + tenant + "' inside the task of the"
					+ " tenant '" + CurrentTenant.BOUND.get() + "'.");
		}
		// A task of the same tenant can run inside this one: the outer task gets its MDC value back afterwards.
		String outerValue = MDC.get(MDC_KEY);
		MDC.put(MDC_KEY, tenant.value());
		try {
			ScopedValue.where(CurrentTenant.BOUND, tenant).run(task);
		}
		finally {
			if (outerValue == null) {
				MDC.remove(MDC_KEY);
			}
			else {
				MDC.put(MDC_KEY, outerValue);
			}
		}
	}

	/** A switch expression, so that a new deployment mode does not compile before it has its own rule. */
	private void checkPermittedInThisMode(TenantId tenant) {
		Optional<String> refusal = switch (mode) {
			case SELF_HOST -> tenant.equals(TenantId.SELF_HOST) ? Optional.empty()
					: Optional.of("only the tenant '" + TenantId.SELF_HOST + "' runs work");
			case CLOUD -> tenant.isReserved() ? Optional.of("no work runs for a reserved tenant") : Optional.empty();
		};
		refusal.ifPresent(reason -> {
			throw new IllegalArgumentException("Cannot run a task for the tenant '" + tenant + "': in the "
					+ mode.propertyValue() + " mode " + reason + ".");
		});
	}

}
