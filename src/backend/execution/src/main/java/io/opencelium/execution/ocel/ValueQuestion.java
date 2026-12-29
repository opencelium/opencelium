package io.opencelium.execution.ocel;

import io.opencelium.execution.reference.WorkflowReference;

public sealed interface ValueQuestion {

	record ReferenceValue(WorkflowReference reference) implements ValueQuestion {

	}

	record ItemValue(String item) implements ValueQuestion {

	}

}
