package io.opencelium.core.invoker;

/**
 * The codes of the warnings of an invoker file, each with 1 fixed message. A warning does not stop the check or the
 * upload of its file: it tells the HTTP client what core changed in the file. An HTTP client compares the code and never
 * the message. A message holds no value of the file, because a value can be a credential.
 * <p>
 * The code is a literal and not the name of the constant, so that a rename of a constant never changes a code.
 */
public enum WarningCode {

	/** An old invoker file has the element {@code icon}, which the invoker format does not have. */
	ICON_REMOVED("icon-removed", "The invoker format has no icon, so the converter removed the element icon.");

	private final String code;

	private final String message;

	WarningCode(String code, String message) {
		this.code = code;
		this.message = message;
	}

	/** @return the warning code in the result */
	public String code() {
		return code;
	}

	/** @return the fixed message of the warning code */
	public String message() {
		return message;
	}

}
