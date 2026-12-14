package io.opencelium.core.invoker.model;

/**
 * The codes of the warnings of an invoker file, each with 1 fixed message. A warning does not stop the check or the
 * upload of its file: it tells the HTTP client what core changed in the file. An HTTP client compares the code and never
 * the message. A message holds no value of the file, because a value can be a credential.
 * <p>
 * The code is a literal and not the name of the constant, so that a rename of a constant never changes a code.
 */
public enum WarningCode {

	/**
	 * At the upload, another invoker of the owner has the invoker name of the file, not case-sensitive, so the new
	 * invoker has the name with {@code _} and a number.
	 */
	NAME_IN_USE("name-in-use",
			"You have an invoker with this invoker name. The new invoker has the name with a number."),

	/** An old invoker file has the element {@code icon}, which the invoker format does not have. */
	ICON_REMOVED("icon-removed", "The invoker format has no icon, so the converter removed the element icon."),

	/**
	 * The old test operation of an old invoker file became an authentication step, so the converter made the first
	 * operation that a connector test can execute the test operation.
	 */
	TEST_OPERATION_CHANGED("test-operation-changed",
			"The old test operation became an authentication step, so another operation is the test operation."),

	/**
	 * The old test operation of an old invoker file became an authentication step, and no operation can be the test
	 * operation of a connector test, so the invoker has no test operation.
	 */
	TEST_OPERATION_REMOVED("test-operation-removed",
			"The old test operation became an authentication step, and no other operation can be the test operation, "
					+ "so the invoker has no test operation."),

	/**
	 * An old invoker file has more than 1 operation with the type test. The first one is the test operation of the old
	 * file, and the converter removed the type test of each other one.
	 */
	EXTRA_TEST_OPERATION("extra-test-operation",
			"The old file has more than 1 operation with the type test, so the converter removed the type test of "
					+ "this operation."),

	/**
	 * The name of a path parameter in an old endpoint has a character that a path parameter name does not permit, so
	 * the converter changed each such character to {@code _}.
	 */
	PATH_PARAMETER_RENAMED("path-parameter-renamed",
			"A path parameter name had a character that it does not permit, so the converter changed it to _."),

	/**
	 * An old request has the header {@code Content-Type} and no body, so the media type has no body to describe. The
	 * converter removed the header, because the request of the invoker format has no header {@code Content-Type}.
	 */
	CONTENT_TYPE_HEADER_REMOVED("content-type-header-removed",
			"The request has no body, so the converter removed its header Content-Type."),

	/**
	 * An old field has a type that the invoker format does not have, so the converter removed the type. A field with
	 * child fields gets the type {@code object}.
	 */
	FIELD_TYPE_REMOVED("field-type-removed",
			"A field had a type that the invoker format does not have, so the converter removed the type."),

	/**
	 * An old {@code success} and {@code fail} have the same status, so the converter makes 1 response of them. The
	 * response needs an error condition for the {@code fail}, and the converter found none: no field is only in the
	 * {@code fail} body, or the status is not a success status, which has no error condition.
	 */
	ERROR_CONDITION_NOT_FOUND("error-condition-not-found",
			"The success and the fail have the same status, but the converter made no error condition: no field is only "
					+ "in the fail body, or the status is not a success status."),

	/**
	 * An old {@code body} has a text or binary media type, for example {@code text/plain} or
	 * {@code application/octet-stream}, and the invoker format has no fields in such a body, so the converter removed
	 * the fields. A body gives 1 warning, not 1 for each field.
	 */
	BODY_FIELDS_REMOVED("body-fields-removed",
			"The body has a text or binary media type, so the converter removed the fields of the body."),

	/**
	 * An element of the old {@code pagination} of an operation has no placeholder {@code @{name}} of its own name in
	 * the request of the operation, so the element has no place to give its text to, and the converter removed it.
	 */
	PAGINATION_PART_REMOVED("pagination-part-removed",
			"An element of the old pagination has no placeholder in the request, so the converter removed it."),

	/**
	 * The converter removed an old {@code pagination}. The operation has no type {@code page}, or the old pagination has
	 * no form in the invoker format, or the converted pagination breaks a rule of the pagination in the invoker format.
	 */
	PAGINATION_REMOVED("pagination-removed",
			"The converter removed the old pagination: its operation is no page operation, or the pagination does not "
					+ "follow the rules of the pagination of the invoker format."),

	/**
	 * A body or a field has more than 1 child field with 1 name, which the invoker format does not permit, so the
	 * converter kept the last one and removed this field.
	 */
	DUPLICATE_FIELD_REMOVED("duplicate-field-removed",
			"A later field has the same name in the same parent, so the converter removed this field."),

	/**
	 * A field has a child element that is not a field, which the invoker format does not have, so the converter
	 * removed the element with the fields in it.
	 */
	FIELD_PART_REMOVED("field-part-removed",
			"A field had a child element that is not a field, so the converter removed it with its content.");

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
