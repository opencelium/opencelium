package io.opencelium.core.config.script;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

/**
 * The script engine of the installation: QuickJS in the process of core, only in the self-host mode. In the cloud mode,
 * core has no script engine. The code of a tenant must not run in the process that holds the secrets of each other tenant,
 * where 1 vulnerability of QuickJS would be a path to them.
 * <p>
 * This is the only place that makes the script engine with QuickJS, so that no other class skips the condition.
 */
@Configuration(proxyBeanMethods = false)
@Conditional(SelfHostMode.class)
class ScriptConfig {

	/** The context closes the script engine at its end, because the script engine is {@link AutoCloseable}. */
	@Bean
	ScriptEngine scriptEngine() {
		return new QuickJsScriptEngine();
	}

}
