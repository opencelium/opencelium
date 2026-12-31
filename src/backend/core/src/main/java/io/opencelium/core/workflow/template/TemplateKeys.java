package io.opencelium.core.workflow.template;

import java.util.List;
import java.util.Optional;

import io.opencelium.core.workflow.shared.WorkflowBody;

record TemplateKeys(List<String> keys) {

	static Optional<TemplateKeys> of(WorkflowBody body) {
		throw new UnsupportedOperationException();
	}

}
