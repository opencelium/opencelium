package io.opencelium.core.invoker.store;

/**
 * The warnings of an item of an upload result, each with 1 fixed code and 1 fixed message. A warning does not stop the
 * upload of its file: core keeps the invoker and tells the HTTP client what it changed. The message is fixed, so it
 * never repeats a value of the file, such as the invoker name.
 */
enum UploadWarning {

	/**
	 * Another invoker of the owner has the invoker name of the file, not case-sensitive, so the new invoker has the
	 * name with {@code _} and a number.
	 */
	NAME_IN_USE("name-in-use",
			"You have an invoker with this invoker name. The new invoker has the name with a number.");

	private final String code;

	private final String message;

	UploadWarning(String code, String message) {
		this.code = code;
		this.message = message;
	}

	/** The code that the HTTP client compares. */
	String code() {
		return code;
	}

	/** The fixed text for a person. */
	String message() {
		return message;
	}

}
