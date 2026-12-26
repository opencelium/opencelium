package io.opencelium.buildrules;

import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

/** Breaks the rule "Only core.config.script makes the script engine with QuickJS": a class that makes its own one. */
class ScriptEngineSample {

	ScriptEngine scriptEngine() {
		return new QuickJsScriptEngine();
	}

}
