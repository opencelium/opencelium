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
	TOO_DEEP("too-deep", "The XML is deeper than 64 levels."),

	/** The invoker format has no element with this name at this place. */
	UNKNOWN_ELEMENT("unknown-element", "The invoker format has no such element at this place."),

	/** The invoker format has no attribute with this name for the element. */
	UNKNOWN_ATTRIBUTE("unknown-attribute", "The invoker format has no such attribute for this element."),

	/** An element that the invoker format requires is not in its parent. */
	MISSING_ELEMENT("missing-element", "A mandatory element is missing."),

	/** An attribute that the invoker format requires is not in its element. */
	MISSING_ATTRIBUTE("missing-attribute", "A mandatory attribute is missing."),

	/** An element occurs more times at its place than the invoker format permits. */
	REPEATED_ELEMENT("repeated-element", "The element occurs more times than the invoker format permits."),

	/** An element that the invoker format gives no text has one. */
	UNEXPECTED_TEXT("unexpected-text", "The element has a text, but the invoker format permits no text in it."),

	/** A value is outside its type, its format, its fixed list or the limits of its text. */
	INVALID_VALUE("invalid-value",
			"The value is outside its type, its format, its fixed list or the limits of its text."),

	/** An element has the same name, ID or status as an earlier element on its level. */
	DUPLICATE_VALUE("duplicate-value", "Another element on the same level has the same name, ID or status.");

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
