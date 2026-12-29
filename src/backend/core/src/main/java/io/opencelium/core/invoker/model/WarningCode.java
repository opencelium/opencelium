package io.opencelium.core.invoker.model;

/** The codes and the messages follow the rules of {@link CheckErrorCode}. */
public enum WarningCode {

	NAME_IN_USE("name-in-use",
			"You have an invoker with this invoker name. The new invoker has the name with a number."),

	ICON_REMOVED("icon-removed", "The invoker format has no icon, so the converter removed the element icon."),

	TEST_OPERATION_CHANGED("test-operation-changed",
			"The old test operation became an authentication step, so another operation is the test operation."),

	TEST_OPERATION_REMOVED("test-operation-removed",
			"The old test operation became an authentication step, and no other operation can be the test operation, "
					+ "so the invoker has no test operation."),

	EXTRA_TEST_OPERATION("extra-test-operation",
			"The old file has more than 1 operation with the type test, so the converter removed the type test of "
					+ "this operation."),

	PATH_PARAMETER_RENAMED("path-parameter-renamed",
			"A path parameter name had a character that it does not permit, so the converter changed it to _."),

	CONTENT_TYPE_HEADER_REMOVED("content-type-header-removed",
			"The request has no body, so the converter removed its header Content-Type."),

	FIELD_TYPE_REMOVED("field-type-removed",
			"A field had a type that the invoker format does not have, so the converter removed the type."),

	ERROR_CONDITION_NOT_FOUND("error-condition-not-found",
			"The success and the fail have the same status, but the converter made no error condition: no field is only "
					+ "in the fail body, or the status is not a success status."),

	BODY_FIELDS_REMOVED("body-fields-removed",
			"The body has a text or binary media type, so the converter removed the fields of the body."),

	PAGINATION_PART_REMOVED("pagination-part-removed",
			"An element of the old pagination has no placeholder in the request, so the converter removed it."),

	PAGINATION_REMOVED("pagination-removed",
			"The converter removed the old pagination: its operation is no page operation, or the pagination does not "
					+ "follow the rules of the pagination of the invoker format."),

	DUPLICATE_FIELD_REMOVED("duplicate-field-removed",
			"A later field has the same name in the same parent, so the converter removed this field."),

	FIELD_PART_REMOVED("field-part-removed",
			"A field had a child element that is not a field, so the converter removed it with its content.");

	private final String code;

	private final String message;

	WarningCode(String code, String message) {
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
