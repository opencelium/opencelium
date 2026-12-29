package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowView;

public sealed interface ReplaceResult {

	record Replaced(WorkflowView workflow) implements ReplaceResult {

	}

	record Invalid(CheckResponse check) implements ReplaceResult {

	}

	record TooLarge() implements ReplaceResult {

	}

	record NameInUse() implements ReplaceResult {

	}

	record NotFound() implements ReplaceResult {

	}

	record RevisionMismatch() implements ReplaceResult {

	}

}
