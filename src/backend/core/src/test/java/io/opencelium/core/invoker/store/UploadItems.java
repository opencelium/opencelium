package io.opencelium.core.invoker.store;

import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.WarningCode;

/**
 * The JSON texts of the items of an upload result that a test expects: the item of a kept invoker, of a kept invoker
 * with a name in use, of a replaced invoker and of a file above the limit of the size. The values must need no JSON
 * escape.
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
	 * The item of a valid file whose invoker name the owner used already: the file name, the invoker key, the invoker
	 * name with the number, {@code created} and exactly 1 warning, {@code name-in-use} with its fixed message.
	 */
	static String createdWithNameInUse(String file, String key, String name) {
		return "{ \"file\": \"" + file + "\", \"key\": \"" + key + "\", \"name\": \"" + name
				+ "\", \"result\": \"created\", \"warnings\": [ { \"code\": \"" + WarningCode.NAME_IN_USE.code()
				+ "\", \"message\": \"" + WarningCode.NAME_IN_USE.message() + "\" } ] }";
	}

	/**
	 * The item of a file that replaced an invoker of the owner: the file name, the invoker key of the replaced invoker,
	 * the invoker name and {@code replaced}, nothing more.
	 */
	static String replaced(String file, String key, String name) {
		return "{ \"file\": \"" + file + "\", \"key\": \"" + key + "\", \"name\": \"" + name
				+ "\", \"result\": \"replaced\" }";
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
