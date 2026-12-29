package io.opencelium.core.variables.store;

import io.opencelium.core.variables.use.UsingWorkflows;

public sealed interface DeleteResult {

	record Deleted() implements DeleteResult {

	}

	record NotFound() implements DeleteResult {

	}

	record InUse(UsingWorkflows workflows) implements DeleteResult {

	}

}
