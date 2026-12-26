package io.opencelium.core.config.script;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;

/**
 * Applies only in the self-host mode. It reads the deployment mode with the parser of the bootstrap properties, because
 * more than 1 spelling is correct. A missing or unknown deployment mode is not the self-host mode here, and the read of
 * the bootstrap properties stops the start with the failure report.
 */
final class SelfHostMode implements Condition {

	@Override
	public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
		return BootstrapProperties.read(Binder.get(context.getEnvironment()), OpenCeliumProperties.DEPLOYMENT_MODE)
			.flatMap(DeploymentMode::parse)
			.filter(DeploymentMode.SELF_HOST::equals)
			.isPresent();
	}

}
