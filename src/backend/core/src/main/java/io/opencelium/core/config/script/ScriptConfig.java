package io.opencelium.core.config.script;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

/**
 * The script engine of the installation: QuickJS in the process of core, only in the self-host mode. In the cloud mode,
 * core has no script engine. The code of a tenant must not run in the process that holds the secrets of each other tenant,
 * where 1 vulnerability of QuickJS would be a path to them.
 * <p>
 * The check of a script at a save and the scripts of the runs use the same object, so they have the same JavaScript and share
 * its threads and its memory. The type of the bean shows both contracts, so each of the 2 finds it.
 * <p>
 * This is the only place that makes the script engine with QuickJS, so that no other class skips the condition.
 */
@Configuration(proxyBeanMethods = false)
@Conditional(SelfHostMode.class)
class ScriptConfig {

	/** The context closes the script engine at its end, because the script engine is {@link AutoCloseable}. */
	@Bean
	QuickJsScriptEngine scriptEngine() {
		return new QuickJsScriptEngine();
	}

}
