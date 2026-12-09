package io.opencelium.core.invoker;

/**
 * The JSON texts of the items of an upload result that a test expects: the item of a kept invoker and the item of a
 * file above the limit of the size. The values must need no JSON escape.
 */
final class UploadItems {

	private UploadItems() {
	}

	/** The item of a valid file: the file name, the invoker key, the invoker name and {@code created}, nothing more. */
	static String created(String file, String key, String name) {
		return "{ \"file\": \"" + file + "\", \"key\": \"" + key + "\", \"name\": \"" + name
				+ "\", \"result\": \"created\" }";
	}

	/**
	 * The item of a file above the limit of the size: exactly 1 error, with its code and its fixed message, and
	 * without a line number, an element path, an invoker key and an invoker name.
	 */
	static String tooLarge(String file) {
		return "{ \"file\": \"" + file + "\", \"result\": \"invalid\", \"errors\": [ { \"code\": \""
				+ CheckErrorCode.INVOKER_TOO_LARGE.code() + "\", \"message\": \""
				+ CheckErrorCode.INVOKER_TOO_LARGE.message() + "\" } ] }";
	}

}
