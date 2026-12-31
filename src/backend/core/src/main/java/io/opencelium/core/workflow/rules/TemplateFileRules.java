package io.opencelium.core.workflow.rules;

import java.util.Optional;

import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptEngine;

public final class TemplateFileRules {

	private TemplateFileRules() {
	}

	/// Only for a file with the known `format`: a later form of the file can have other fields.
	public static CheckResult examine(WorkflowBody file, Optional<ScriptEngine> scriptEngine) {
		throw new UnsupportedOperationException();
	}

}
