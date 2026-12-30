package io.opencelium.core.variables.store;

import io.opencelium.core.variables.use.GlobalVariableUses;

public sealed interface DeleteResult {

	record Deleted() implements DeleteResult {

	}

	record NotFound() implements DeleteResult {

	}

	record InUse(GlobalVariableUses uses) implements DeleteResult {

	}

}
