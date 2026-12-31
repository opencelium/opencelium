package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.shared.WorkflowView;

public sealed interface MakeResult {

	record Made(WorkflowView workflow) implements MakeResult {

	}

	record Invalid(CheckResult check) implements MakeResult {

	}

	record TooLarge() implements MakeResult {

	}

	record NameInUse() implements MakeResult {

	}

}
