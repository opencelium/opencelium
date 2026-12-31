package io.opencelium.core.workflow.rules;

import java.util.Map;
import java.util.Optional;

import io.opencelium.execution.script.ScriptEngine;

public final class TemplateDraftRules {

	private TemplateDraftRules() {
	}

	public static CheckResult examine(Map<String, ?> draft, Optional<ScriptEngine> scriptEngine) {
		throw new UnsupportedOperationException();
	}

}
