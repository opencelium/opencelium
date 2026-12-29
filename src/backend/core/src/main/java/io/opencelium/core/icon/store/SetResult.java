package io.opencelium.core.icon.store;

/** Each result other than {@link Stored} kept nothing, and the old icon stays. */
sealed interface SetResult {

	record Stored(String fingerprint) implements SetResult {

	}

	/**
	 * The kind is unknown, the subject does not exist in the current tenant, or the OpenCelium user has no access to
	 * it. The service read nothing of the body.
	 */
	record NoSubject() implements SetResult {

	}

	/** The body has too many bytes, or the width or the height of the image is above its limit. */
	record TooLarge() implements SetResult {

	}

	record NotSupported() implements SetResult {

	}

	/**
	 * Another upload of the same OpenCelium user did not end in time, too many uploads of the user wait already, or no
	 * place for a decode got free in time. The same upload can succeed later.
	 */
	record Busy() implements SetResult {

	}

}
