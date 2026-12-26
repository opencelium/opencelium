package io.opencelium.core.icon.store;

/** The result of a set of an icon. */
sealed interface SetResult {

	/**
	 * The service kept the clean copy of the upload as the icon of the subject.
	 *
	 * @param fingerprint the fingerprint of the kept PNG
	 */
	record Stored(String fingerprint) implements SetResult {

	}

	/**
	 * The kind is unknown, the subject does not exist in the current tenant, or the OpenCelium user has no access to
	 * it. The service read nothing of the body and kept nothing.
	 */
	record NoSubject() implements SetResult {

	}

	/**
	 * The body has more than 5 MB, or the header of the image declares a width or a height above 4096 pixels. The
	 * service kept nothing, and the old icon stays.
	 */
	record TooLarge() implements SetResult {

	}

	/**
	 * The media type is no PNG and no JPEG, or the content is no PNG and no JPEG that core reads. The service kept
	 * nothing, and the old icon stays.
	 */
	record NotSupported() implements SetResult {

	}

	/**
	 * Another upload of the same OpenCelium user did not end while this upload waited, too many uploads of the user
	 * wait already, or no place for a decode got free in time. The service kept nothing, and the old icon stays. The
	 * same upload can succeed later.
	 */
	record Busy() implements SetResult {

	}

}
