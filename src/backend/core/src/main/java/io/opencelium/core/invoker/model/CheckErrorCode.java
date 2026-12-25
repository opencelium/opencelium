package io.opencelium.core.invoker.model;

/**
 * The error codes of the check result of an invoker file, each with 1 fixed message. An HTTP client compares the code
 * and never the message, for the life of the invoker format. A message holds no value of the file: a value can be a
 * credential, and a message of the XML parser can name a part of the file.
 * <p>
 * The code is a literal and not the name of the constant, so that a rename of a constant never changes a code.
 */
public enum CheckErrorCode {

	/** The file has a document type definition. */
	DOCTYPE_NOT_ALLOWED("doctype-not-allowed",
			"The file has a document type definition (DOCTYPE). An invoker file must not have one."),

	/** The file is not well-formed XML. */
	SYNTAX_ERROR("syntax-error", "The file is not well-formed XML."),

	/** An element of the file is deeper than 64 levels. */
	TOO_DEEP("too-deep", "The XML is deeper than 64 levels."),

	/**
	 * The file is larger than the limit of the setting {@value InvokerConfig#MAX_SIZE_MB}. The error is about the whole
	 * file, so it has no line number and no element path.
	 */
	INVOKER_TOO_LARGE("invoker-too-large",
			"The invoker file is larger than the limit of the setting " + InvokerConfig.MAX_SIZE_MB + "."),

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

	/** A protected item has a default value. */
	ITEM_VALUE_NOT_ALLOWED("item-value-not-allowed", "Only a public item has a default value."),

	/** A private item has a required flag. */
	ITEM_REQUIRED_NOT_ALLOWED("item-required-not-allowed", "A private item has no required flag."),

	/** A private item has no text, which gives the rule for its value. */
	MISSING_ITEM_TEXT("missing-item-text", "A private item has a text, which gives the rule for its value."),

	/** The default value of a public item has a placeholder or a step reference. */
	ITEM_REFERENCE_NOT_ALLOWED("item-reference-not-allowed",
			"The default value of a public item has no placeholder and no step reference. "
					+ "A backslash before an opening brace gives the brace as a character."),

	/** An item that is no computed item has the attribute {@code encode}. */
	ENCODE_NOT_ALLOWED("encode-not-allowed",
			"Only a computed item has the attribute encode: a private item whose text is no step reference."),

	/** An item that is no step item has the attribute {@code lifetime}. */
	LIFETIME_NOT_ALLOWED("lifetime-not-allowed",
			"Only a step item has the attribute lifetime: a private item whose text is a step reference."),

	/** The {@code lifetime} of a step item is no whole number of seconds and no step reference to its own step. */
	INVALID_LIFETIME("invalid-lifetime", "A lifetime is a whole number from 1 to 2147483647 without a 0 at the start, "
			+ "or a step reference to the authentication step of the text of the item."),

	/** A text has an opening brace without a closing brace, or a placeholder with an item name that is not correct. */
	INVALID_PLACEHOLDER("invalid-placeholder",
			"A placeholder has no closing brace, or its item name is not correct."),

	/** A placeholder names an item that the config does not have. */
	UNKNOWN_ITEM("unknown-item", "The placeholder names no item of the config."),

	/** A step reference is in a text that is neither the text of a step item nor a {@code lifetime}. */
	STEP_REFERENCE_NOT_ALLOWED("step-reference-not-allowed",
			"A step reference occurs only in the text of a step item and in a lifetime."),

	/** The step ID of a step reference is the ID of no authentication step. */
	UNKNOWN_STEP("unknown-step", "The step reference names no authentication step of the invoker."),

	/** The text of a step item has text before its step reference or after its closing brace. */
	EXTRA_STEP_ITEM_TEXT("extra-step-item-text",
			"The text of a step item is 1 step reference and no other character. Repair this text first: "
					+ "until then, the check does not look for unused authentication steps."),

	/** A step reference has no closing brace, no step ID or no path. */
	INVALID_STEP_REFERENCE("invalid-step-reference",
			"A step reference is an opening brace, #, a step ID, a dot, a path and a closing brace. "
					+ "Repair this text first: until then, the check does not look for unused authentication steps."),

	/** An item is on a chain of placeholders and step references that leads from the item back to the item. */
	REFERENCE_CYCLE("reference-cycle",
			"The item is on a reference cycle: a chain of placeholders and step references from the item back "
					+ "to the item."),

	/** No step item names an authentication step in its text, so the step never runs. */
	UNUSED_STEP("unused-step",
			"No step item names the authentication step. A step runs only when an operation uses 1 of its step "
					+ "items."),

	/** The ID of an authentication step is also the ID of an operation in {@code operations}. */
	STEP_ID_IN_USE("step-id-in-use", "The ID of an authentication step is not the ID of an operation."),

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

	/** An array parameter, field, {@code items} or body has no element {@code items}. */
	MISSING_ITEMS("missing-items", "An array has items, the shape of each element."),

	/** A parameter that is no array has the attribute {@code style} or {@code explode}. */
	ARRAY_OPTION_NOT_ALLOWED("array-option-not-allowed",
			"Only an array parameter has the attributes style and explode."),

	/** The style of an array parameter does not fit its place. */
	INVALID_STYLE("invalid-style", "The style does not fit the place: matrix, label or simple for a path parameter; "
			+ "form, spaceDelimited or pipeDelimited for a query parameter."),

	/** A request has the header {@code Content-Type}, which the media type of its body gives. */
	CONTENT_TYPE_HEADER_NOT_ALLOWED("content-type-header-not-allowed",
			"A request has no header Content-Type. The contentType of the body gives it."),

	/** The name of a request header is no token of HTTP, for example because it has a space. */
	INVALID_HEADER_NAME("invalid-header-name",
			"The name of a request header has only letters A to Z or a to z, digits and the characters "
					+ "!#$%&'*+-.^_`|~."),

	/** The text of a request header around its placeholders has a character that a header cannot have. */
	INVALID_HEADER_VALUE("invalid-header-value",
			"The value of a request header has a line break, another control character or a character outside "
					+ "ISO-8859-1."),

	/**
	 * The {@code contentType} of a body is no type and subtype, it has a wildcard, or it has a control character. In a
	 * request, it can also have a character outside ISO-8859-1.
	 */
	INVALID_MEDIA_TYPE("invalid-media-type", "The contentType is not a media type such as application/json."),

	/** A body with a text or binary media type has a type, a field or {@code items}. */
	BODY_FIELDS_NOT_ALLOWED("body-fields-not-allowed",
			"A body with a text or binary media type has no type, no fields and no items."),

	/** A body that is not a JSON body has the attribute {@code graphql}. */
	GRAPHQL_NOT_ALLOWED("graphql-not-allowed", "Only a JSON body has the attribute graphql."),

	/** A GraphQL body has no top-level field {@code query} with a text. */
	MISSING_GRAPHQL_QUERY("missing-graphql-query", "A GraphQL body has the field query, a text."),

	/** An XML body is an array, or it has no field or more than 1, or its field is an attribute, a text or an array. */
	INVALID_XML_ROOT("invalid-xml-root", "An XML body is an object with exactly 1 field, the root element."),

	/** The name of a field of an XML body is no XML name, no attribute name and not {@code #text}. */
	INVALID_XML_NAME("invalid-xml-name",
			"In an XML body, a field name is an XML name with an optional prefix, @ and such a name, or #text."),

	/** An attribute or the text of an element of an XML body has the type {@code object} or {@code array}. */
	XML_VALUE_NOT_SIMPLE("xml-value-not-simple",
			"An attribute and #text have a value of the type string, integer, number or boolean."),

	/** A field or {@code items} that is neither an object nor an array has child fields. */
	FIELDS_NOT_ALLOWED("fields-not-allowed", "Only an object or an array has child fields."),

	/** A body, field or {@code items} that is not an array has {@code items}. */
	ITEMS_NOT_ALLOWED("items-not-allowed", "Only an array has items."),

	/** A field that is not in an array has an index. */
	INDEXED_FIELD_NOT_ALLOWED("indexed-field-not-allowed", "Only an array has indexed fields."),

	/** A field of an array has no index. */
	MISSING_INDEX("missing-index", "A field of an array is an indexed field: it has an index."),

	/** The index of an indexed field is not less than the number of indexed fields of its array, or it repeats. */
	INVALID_INDEX("invalid-index",
			"The indexes of the indexed fields of an array start at 0 and have no gap and no repeat."),

	/** A field has no name where it needs one. */
	MISSING_NAME("missing-name",
			"A field has a name. Only an indexed field of an array outside an XML body has none."),

	/** An indexed field of an array outside an XML body has a name. */
	NAME_WITH_INDEX_NOT_ALLOWED("name-with-index-not-allowed",
			"Outside an XML body, an indexed field has no name: the index is in its place."),

	/** A field or {@code items} outside a multipart body has the format {@code binary}. */
	BINARY_NOT_ALLOWED("binary-not-allowed", "Only a field of a multipart body has the format binary."),

	/** The status of a response is no HTTP status code from 100 to 599, no range from 1XX to 5XX and not default. */
	INVALID_STATUS("invalid-status",
			"A status is an HTTP status code from 100 to 599, a range from 1XX to 5XX, or default."),

	/** A response for a status that is no success status and not default has an error condition. */
	ERROR_CONDITION_NOT_ALLOWED("error-condition-not-allowed",
			"Only a response for a success status (2XX) or default has error conditions."),

	/** An error condition has not exactly 1 of {@code exists}, {@code equals} and {@code contains}, or lacks a path. */
	INVALID_ERROR_CONDITION("invalid-error-condition",
			"An error condition has exactly 1 of exists, equals and contains. exists and equals need a path."),

	/**
	 * The path of an error condition, of a step reference or of an attribute of a pagination is outside the path
	 * dialect: its form, its JSONPath or its length.
	 */
	INVALID_PATH("invalid-path",
			"A path has 500 characters or less. It is body.$ or header.$ and a JSONPath without the text =~. "
					+ "In a step item, repair the path first: until then, the check does not look for unused "
					+ "authentication steps."),

	/** The attribute {@code test} of the operations is not the ID of an operation of the file. */
	UNKNOWN_TEST_OPERATION("unknown-test-operation", "The attribute test names no operation of the invoker."),

	/** A required parameter, header or field of the request of the test operation has no default value. */
	MISSING_TEST_DEFAULT("missing-test-default", "The test operation runs without input, "
			+ "so each of its required parameters, headers and fields has a default value."),

	/** A required parameter, header or field of the request of an authentication step has no default value. */
	MISSING_STEP_DEFAULT("missing-step-default", "An authentication step runs without input, "
			+ "so each of its required parameters, headers and fields has a default value."),

	/** A pagination has an attribute that its paging kind does not permit. */
	PAGINATION_ATTRIBUTE_NOT_ALLOWED("pagination-attribute-not-allowed",
			"The paging kind does not permit this attribute. Only offset, page and cursor have a target "
					+ "(param, header or field), and only cursor and link have next."),

	/** A pagination of the kind {@code offset}, {@code page} or {@code cursor} has no target. */
	MISSING_TARGET("missing-target",
			"A pagination of the kind offset, page or cursor has a target: param, header or field."),

	/** A pagination of the kind {@code cursor} or {@code link} has no {@code next}. */
	MISSING_NEXT("missing-next", "A pagination of the kind cursor or link has the attribute next."),

	/** A pagination has a second or a third target. */
	EXTRA_TARGET("extra-target", "A pagination has 1 target only: param, header or field."),

	/** The target of a pagination names no parameter, header or field of the request of its operation. */
	UNKNOWN_TARGET("unknown-target", "The target names no parameter, header or field of the request. "
			+ "A field target is the names of the parent fields and the field, with . between them."),

	/** A {@code param} target names a parameter that is not a query parameter. */
	TARGET_NOT_QUERY("target-not-query", "A param target names a query parameter of the request."),

	/** The target of an {@code offset} or {@code page} pagination has no type or default value that fits. */
	INVALID_START_VALUE("invalid-start-value", "The target of an offset or page pagination has the type integer "
			+ "or no type, and a whole number of 0 or more as its default value."),

	/** A path of a pagination can name more than 1 place, or it has a function. */
	INDEFINITE_PATH("indefinite-path", "A path of a pagination names 1 place. It has no wildcard, no deep scan (..), "
			+ "no filter, no slice, no list of names or indexes and no function."),

	/** The {@code items} path of a pagination does not read the response body. */
	ITEMS_NOT_BODY_PATH("items-not-body-path",
			"The items path of a pagination starts with body.$, because the page array is in the response body.");

	private final String code;

	private final String message;

	CheckErrorCode(String code, String message) {
		this.code = code;
		this.message = message;
	}

	/** @return the error code in the check result: lower-case letters and hyphens */
	public String code() {
		return code;
	}

	/** @return the fixed message of the error code */
	public String message() {
		return message;
	}

}
