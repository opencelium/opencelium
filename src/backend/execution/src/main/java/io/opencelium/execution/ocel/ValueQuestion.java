package io.opencelium.execution.ocel;

import io.opencelium.execution.reference.WorkflowReference;

/** What a node asks {@link RunValues} for. */
public sealed interface ValueQuestion {

	/** The value of a reference, for example <code>{#createCI_1.rs.body.$.id}</code>. */
	record ReferenceValue(WorkflowReference reference) implements ValueQuestion {

	}

	/** The value of a placeholder in an expression, for example <code>{url}</code>. */
	record ItemValue(String item) implements ValueQuestion {

	}

}
