package io.opencelium.buildrules;

import io.opencelium.execution.script.QuickJsScriptEngine;
import io.opencelium.execution.script.ScriptEngine;

/** Breaks the rule "Only core.config.script makes the script engine with QuickJS": a class that makes its own one. */
class ScriptEngineSample {

	ScriptEngine scriptEngine() {
		return new QuickJsScriptEngine();
	}

}
