package io.opencelium.core.config.script;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.config.SelfHostMode;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

/**
 * Never in the cloud mode: the code of a tenant would run in the process that holds the secrets of each other tenant,
 * and 1 vulnerability of QuickJS would be a path to them.
 */
@Configuration(proxyBeanMethods = false)
@Conditional(SelfHostMode.class)
class ScriptConfig {

	@Bean
	QuickJsScriptEngine scriptEngine() {
		return new QuickJsScriptEngine();
	}

}
