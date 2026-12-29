package io.opencelium.core.variables.store;

import io.opencelium.core.variables.shared.GlobalVariableView;

public sealed interface UpdateResult {

	record Updated(GlobalVariableView variable) implements UpdateResult {

	}

	record NameInUse() implements UpdateResult {

	}

	record NotFound() implements UpdateResult {

	}

	record RevisionMismatch() implements UpdateResult {

	}

}
