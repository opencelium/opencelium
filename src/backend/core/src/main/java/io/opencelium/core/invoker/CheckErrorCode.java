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
	DUPLICATE_VALUE("duplicate-value", "Another element on the same level has the same name, ID or status."),

	/** An ID has a wrong length, does not start with a letter, or has a character that is not allowed. */
	INVALID_ID("invalid-id", "An ID has 1 to 100 characters. It starts with a letter A to Z or a to z "
			+ "and has only these letters, digits, _ and -."),

	/** The name of an item is empty, has a brace or a white space character, or starts with a hash. */
	INVALID_ITEM_NAME("invalid-item-name",
			"An item name is not empty, has no brace and no white space, and does not start with #."),

	/** A protected or a private item has a default value. */
	ITEM_VALUE_NOT_ALLOWED("item-value-not-allowed", "Only a public item has a default value."),

	/** A private item has a required flag. */
	ITEM_REQUIRED_NOT_ALLOWED("item-required-not-allowed", "A private item has no required flag."),

	/** A text has an opening brace without a closing brace, or a placeholder with an item name that is not correct. */
	INVALID_PLACEHOLDER("invalid-placeholder",
			"A placeholder has no closing brace, or its item name is not correct."),

	/** A placeholder names an item that the config does not have. */
	UNKNOWN_ITEM("unknown-item", "The placeholder names no item of the config."),

	/** The URL of a request has a query string. */
	QUERY_IN_URL("query-in-url",
			"The URL has a query string. Give each query parameter as a parameter of the request."),

	/** A path parameter has the required flag {@code false}. */
	PATH_PARAMETER_NOT_REQUIRED("path-parameter-not-required", "A path parameter is always required."),

	/** The name of a path parameter is not an ID, or it has a hyphen. */
	INVALID_PATH_PARAMETER_NAME("invalid-path-parameter-name",
			"The name of a path parameter has 1 to 100 characters. It starts with a letter A to Z or a to z "
					+ "and has only these letters, digits and _."),

	/** The path of the URL of a request has no {@code :name} for 1 of its path parameters. */
	PATH_PARAMETER_NOT_IN_URL("path-parameter-not-in-url",
			"The path of the URL has no :name for this path parameter."),

	/** The path of the URL of a request has a {@code :name} that names no path parameter of the request. */
	UNKNOWN_PATH_PARAMETER("unknown-path-parameter",
			"A :name in the path of the URL names no path parameter of the request."),

	/** An array parameter has no element {@code items}. */
	MISSING_ITEMS("missing-items", "An array has items, the shape of each element."),

	/** A parameter that is no array has the attribute {@code style} or {@code explode}. */
	ARRAY_OPTION_NOT_ALLOWED("array-option-not-allowed",
			"Only an array parameter has the attributes style and explode."),

	/** The style of an array parameter does not fit its place. */
	INVALID_STYLE("invalid-style", "The style does not fit the place: matrix, label or simple for a path parameter; "
			+ "form, spaceDelimited or pipeDelimited for a query parameter."),

	/** A request has the header {@code Content-Type}, which the media type of its body gives. */
	CONTENT_TYPE_HEADER_NOT_ALLOWED("content-type-header-not-allowed",
			"A request has no header Content-Type. The contentType of the body gives it.");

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
