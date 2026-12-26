package io.opencelium.buildrules;

import java.util.function.Supplier;

import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

/** Breaks the rule "Only core.config.script makes the script engine with QuickJS": the constructor as a function. */
class ScriptEngineReferenceSample {

	Supplier<ScriptEngine> scriptEngine() {
		return QuickJsScriptEngine::new;
	}

}
