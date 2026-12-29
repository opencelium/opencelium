package io.opencelium.core.icon.store;

sealed interface SetResult {

	record Stored(String fingerprint) implements SetResult {

	}

	record NoSubject() implements SetResult {

	}

	record TooLarge() implements SetResult {

	}

	record NotSupported() implements SetResult {

	}

	record Busy() implements SetResult {

	}

}
