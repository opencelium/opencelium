package io.opencelium.core.invoker;

/**
 * The error codes of the check result of an invoker file, each with 1 fixed message. An HTTP client compares the code
 * and never the message, for the life of the invoker format. A message holds no value of the file: a value can be a
 * credential, and a message of the XML parser can name a part of the file.
 * <p>
 * The code is a literal and not the name of the constant, so that a rename of a constant never changes a code.
 */
enum CheckErrorCode {

	/** The file has a document type definition. */
	DOCTYPE_NOT_ALLOWED("doctype-not-allowed",
			"The file has a document type definition (DOCTYPE). An invoker file must not have one."),

	/** The file is not well-formed XML. */
	SYNTAX_ERROR("syntax-error", "The file is not well-formed XML."),

	/** An element of the file is deeper than 64 levels. */
	TOO_DEEP("too-deep", "The XML is deeper than 64 levels.");

	private final String code;

	private final String message;

	CheckErrorCode(String code, String message) {
		this.code = code;
		this.message = message;
	}

	/** @return the error code in the check result: lower-case letters and hyphens */
	String code() {
		return code;
	}

	/** @return the fixed message of the error code */
	String message() {
		return message;
	}

}
