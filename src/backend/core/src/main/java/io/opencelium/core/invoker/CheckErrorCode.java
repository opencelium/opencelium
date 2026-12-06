package io.opencelium.core.invoker;

/**
 * The error codes of the check result of an invoker file, each with 1 fixed message. An HTTP client compares the code
 * and never the message, for the life of the invoker format. A message holds no value of the file: a value can be a
 * credential, and a message of the XML parser can name a part of the file.
 */
enum CheckErrorCode {

	/** The file has a document type definition. */
	DOCTYPE_NOT_ALLOWED,

	/** The file is not well-formed XML. */
	SYNTAX_ERROR,

	/** An element of the file is deeper than 64 levels. */
	TOO_DEEP;

	/** @return the error code in the check result: lower-case letters and hyphens */
	String code() {
		throw new UnsupportedOperationException();
	}

	/** @return the fixed message of the error code */
	String message() {
		throw new UnsupportedOperationException();
	}

}
