package io.opencelium.buildrules;

import java.util.function.Supplier;

import io.opencelium.execution.script.QuickJsScriptEngine;
import io.opencelium.execution.script.ScriptEngine;

/** Breaks the rule "Only core.config.script makes the script engine with QuickJS": the constructor as a function. */
class ScriptEngineReferenceSample {

	Supplier<ScriptEngine> scriptEngine() {
		return QuickJsScriptEngine::new;
	}

}
