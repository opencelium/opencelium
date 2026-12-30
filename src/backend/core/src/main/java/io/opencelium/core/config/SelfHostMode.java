package io.opencelium.core.config;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** More than 1 spelling of the deployment mode is correct, and a {@code @ConditionalOnProperty} would miss one. */
public final class SelfHostMode implements Condition {

	@Override
	public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
		return BootstrapProperties.read(Binder.get(context.getEnvironment()), OpenCeliumProperties.DEPLOYMENT_MODE)
			.flatMap(DeploymentMode::parse)
			.filter(DeploymentMode.SELF_HOST::equals)
			.isPresent();
	}

}
