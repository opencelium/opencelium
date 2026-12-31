package io.opencelium.core.invoker.model;

/**
 * An HTTP client compares the code, so a code must not change, also when its constant gets another name. A message must
 * hold no value of the file, because a value can be a credential.
 */
public enum CheckErrorCode {

	DOCTYPE_NOT_ALLOWED("doctype-not-allowed",
			"The file has a document type definition (DOCTYPE). An invoker file must not have one."),

	SYNTAX_ERROR("syntax-error", "The file is not well-formed XML."),

	TOO_DEEP("too-deep", "The XML is deeper than 64 levels."),

	INVOKER_TOO_LARGE("invoker-too-large",
			"The invoker file is larger than the limit of the setting " + InvokerConfig.MAX_SIZE_MB + "."),

	UNKNOWN_ELEMENT("unknown-element", "The invoker format has no such element at this place."),

	UNKNOWN_ATTRIBUTE("unknown-attribute", "The invoker format has no such attribute for this element."),

	MISSING_ELEMENT("missing-element", "A mandatory element is missing."),

	MISSING_ATTRIBUTE("missing-attribute", "A mandatory attribute is missing."),

	REPEATED_ELEMENT("repeated-element", "The element occurs more times than the invoker format permits."),

	UNEXPECTED_TEXT("unexpected-text", "The element has a text, but the invoker format permits no text in it."),

	INVALID_VALUE("invalid-value",
			"The value is outside its type, its format, its fixed list or the limits of its text."),

	DUPLICATE_VALUE("duplicate-value", "Another element on the same level has the same name, ID or status."),

	INVALID_ID("invalid-id", "An ID has 1 to 100 characters. It starts with a letter A to Z or a to z "
			+ "and has only these letters, digits, _ and -."),

	INVALID_ITEM_NAME("invalid-item-name",
			"An item name is not empty, has no brace and no white space, and does not start with #."),

	ITEM_VALUE_NOT_ALLOWED("item-value-not-allowed", "Only a public item has a default value."),

	ITEM_REQUIRED_NOT_ALLOWED("item-required-not-allowed", "A private item has no required flag."),

	MISSING_ITEM_TEXT("missing-item-text", "A private item has a text, which gives the rule for its value."),

	ITEM_REFERENCE_NOT_ALLOWED("item-reference-not-allowed",
			"The default value of a public item has no placeholder and no step reference. "
					+ "A backslash before an opening brace gives the brace as a character."),

	ENCODE_NOT_ALLOWED("encode-not-allowed",
			"Only a computed item has the attribute encode: a private item whose text is no step reference."),

	LIFETIME_NOT_ALLOWED("lifetime-not-allowed",
			"Only a step item has the attribute lifetime: a private item whose text is a step reference."),

	INVALID_LIFETIME("invalid-lifetime", "A lifetime is a whole number from 1 to 2147483647 without a 0 at the start, "
			+ "or a step reference to the authentication step of the text of the item."),

	INVALID_PLACEHOLDER("invalid-placeholder",
			"A placeholder has no closing brace, or its item name is not correct."),

	UNKNOWN_ITEM("unknown-item", "The placeholder names no item of the config."),

	STEP_REFERENCE_NOT_ALLOWED("step-reference-not-allowed",
			"A step reference occurs only in the text of a step item and in a lifetime."),

	UNKNOWN_STEP("unknown-step", "The step reference names no authentication step of the invoker."),

	EXTRA_STEP_ITEM_TEXT("extra-step-item-text",
			"The text of a step item is 1 step reference and no other character. Repair this text first: "
					+ "until then, the check does not look for unused authentication steps."),

	INVALID_STEP_REFERENCE("invalid-step-reference",
			"A step reference is an opening brace, #, a step ID, a dot, a path and a closing brace. "
					+ "Repair this text first: until then, the check does not look for unused authentication steps."),

	REFERENCE_CYCLE("reference-cycle",
			"The item is on a reference cycle: a chain of placeholders and step references from the item back "
					+ "to the item."),

	UNUSED_STEP("unused-step",
			"No step item names the authentication step. A step runs only when an operation uses 1 of its step "
					+ "items."),

	STEP_ID_IN_USE("step-id-in-use", "The ID of an authentication step is not the ID of an operation."),

	QUERY_IN_URL("query-in-url",
			"The URL has a query string. Give each query parameter as a parameter of the request."),

	PATH_PARAMETER_NOT_REQUIRED("path-parameter-not-required", "A path parameter is always required."),

	INVALID_PATH_PARAMETER_NAME("invalid-path-parameter-name",
			"The name of a path parameter has 1 to 100 characters. It starts with a letter A to Z or a to z "
					+ "and has only these letters, digits and _."),

	PATH_PARAMETER_NOT_IN_URL("path-parameter-not-in-url",
			"The path of the URL has no :name for this path parameter."),

	UNKNOWN_PATH_PARAMETER("unknown-path-parameter",
			"A :name in the path of the URL names no path parameter of the request."),

	MISSING_ITEMS("missing-items", "An array has items, the shape of each element."),

	ARRAY_OPTION_NOT_ALLOWED("array-option-not-allowed",
			"Only an array parameter has the attributes style and explode."),

	INVALID_STYLE("invalid-style", "The style does not fit the place: matrix, label or simple for a path parameter; "
			+ "form, spaceDelimited or pipeDelimited for a query parameter."),

	CONTENT_TYPE_HEADER_NOT_ALLOWED("content-type-header-not-allowed",
			"A request has no header Content-Type. The contentType of the body gives it."),

	INVALID_HEADER_NAME("invalid-header-name",
			"The name of a request header has only letters A to Z or a to z, digits and the characters "
					+ "!#$%&'*+-.^_`|~."),

	INVALID_HEADER_VALUE("invalid-header-value",
			"The value of a request header has a line break, another control character or a character outside "
					+ "ISO-8859-1."),

	INVALID_MEDIA_TYPE("invalid-media-type", "The contentType is not a media type such as application/json."),

	BODY_FIELDS_NOT_ALLOWED("body-fields-not-allowed",
			"A body with a text or binary media type has no type, no fields and no items."),

	GRAPHQL_NOT_ALLOWED("graphql-not-allowed", "Only a JSON body has the attribute graphql."),

	MISSING_GRAPHQL_QUERY("missing-graphql-query", "A GraphQL body has the field query, a text."),

	INVALID_XML_ROOT("invalid-xml-root", "An XML body is an object with exactly 1 field, the root element."),

	INVALID_XML_NAME("invalid-xml-name",
			"In an XML body, a field name is an XML name with an optional prefix, @ and such a name, or #text."),

	XML_VALUE_NOT_SIMPLE("xml-value-not-simple",
			"An attribute and #text have a value of the type string, integer, number or boolean."),

	FIELDS_NOT_ALLOWED("fields-not-allowed", "Only an object or an array has child fields."),

	ITEMS_NOT_ALLOWED("items-not-allowed", "Only an array has items."),

	INDEXED_FIELD_NOT_ALLOWED("indexed-field-not-allowed", "Only an array has indexed fields."),

	MISSING_INDEX("missing-index", "A field of an array is an indexed field: it has an index."),

	INVALID_INDEX("invalid-index",
			"The indexes of the indexed fields of an array start at 0 and have no gap and no repeat."),

	MISSING_NAME("missing-name",
			"A field has a name. Only an indexed field of an array outside an XML body has none."),

	NAME_WITH_INDEX_NOT_ALLOWED("name-with-index-not-allowed",
			"Outside an XML body, an indexed field has no name: the index is in its place."),

	BINARY_NOT_ALLOWED("binary-not-allowed", "Only a field of a multipart body has the format binary."),

	INVALID_STATUS("invalid-status",
			"A status is an HTTP status code from 100 to 599, a range from 1XX to 5XX, or default."),

	ERROR_CONDITION_NOT_ALLOWED("error-condition-not-allowed",
			"Only a response for a success status (2XX) or default has error conditions."),

	INVALID_ERROR_CONDITION("invalid-error-condition",
			"An error condition has exactly 1 of exists, equals and contains. exists and equals need a path."),

	INVALID_PATH("invalid-path",
			"A path has 500 characters or less. It is body.$ or header.$ and a JSONPath without the text =~. "
					+ "In a step item, repair the path first: until then, the check does not look for unused "
					+ "authentication steps."),

	INVALID_REFUSAL_RULE("invalid-refusal-rule",
			"A refusal rule has a status code from 200 to 299 or from 400 to 599, and its contains has 1 to 200 "
					+ "characters. A status code from 200 to 299 needs contains."),

	UNKNOWN_TEST_OPERATION("unknown-test-operation", "The attribute test names no operation of the invoker."),

	MISSING_TEST_DEFAULT("missing-test-default", "The test operation runs without input, "
			+ "so each of its required parameters, headers and fields has a default value."),

	MISSING_STEP_DEFAULT("missing-step-default", "An authentication step runs without input, "
			+ "so each of its required parameters, headers and fields has a default value."),

	PAGINATION_ATTRIBUTE_NOT_ALLOWED("pagination-attribute-not-allowed",
			"The paging kind does not permit this attribute. Only offset, page and cursor have a target "
					+ "(param, header or field), and only cursor and link have next."),

	MISSING_TARGET("missing-target",
			"A pagination of the kind offset, page or cursor has a target: param, header or field."),

	MISSING_NEXT("missing-next", "A pagination of the kind cursor or link has the attribute next."),

	EXTRA_TARGET("extra-target", "A pagination has 1 target only: param, header or field."),

	UNKNOWN_TARGET("unknown-target", "The target names no parameter, header or field of the request. "
			+ "A field target is the names of the parent fields and the field, with . between them."),

	TARGET_NOT_QUERY("target-not-query", "A param target names a query parameter of the request."),

	INVALID_START_VALUE("invalid-start-value", "The target of an offset or page pagination has the type integer "
			+ "or no type, and a whole number of 0 or more as its default value."),

	INDEFINITE_PATH("indefinite-path", "A path of a pagination names 1 place. It has no wildcard, no deep scan (..), "
			+ "no filter, no slice, no list of names or indexes and no function."),

	ITEMS_NOT_BODY_PATH("items-not-body-path",
			"The items path of a pagination starts with body.$, because the page array is in the response body.");

	private final String code;

	private final String message;

	CheckErrorCode(String code, String message) {
		this.code = code;
		this.message = message;
	}

	public String code() {
		return code;
	}

	public String message() {
		return message;
	}

}
