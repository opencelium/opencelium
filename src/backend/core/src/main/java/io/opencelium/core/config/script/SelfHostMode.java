package io.opencelium.core.config.script;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;

/** More than 1 spelling of the deployment mode is correct, and a {@code @ConditionalOnProperty} would miss one. */
final class SelfHostMode implements Condition {

	@Override
	public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
		return BootstrapProperties.read(Binder.get(context.getEnvironment()), OpenCeliumProperties.DEPLOYMENT_MODE)
			.flatMap(DeploymentMode::parse)
			.filter(DeploymentMode.SELF_HOST::equals)
			.isPresent();
	}

}
