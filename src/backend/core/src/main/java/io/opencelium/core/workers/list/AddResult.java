package io.opencelium.core.workers.list;

sealed interface AddResult {

	/// Also for a worker that an admin added before.
	record Added() implements AddResult {

	}

	record NotFound() implements AddResult {

	}

	record NameNotUnique() implements AddResult {

	}

}
