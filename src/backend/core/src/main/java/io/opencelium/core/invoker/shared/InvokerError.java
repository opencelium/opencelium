package io.opencelium.core.invoker.shared;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.config.MultipartConfig;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.ErrorField;
import io.opencelium.core.invoker.model.InvokerConfig;

/**
 * The error responses of the invoker endpoints. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response
 * never repeats a value of the file: a value can be a credential. A file with errors is not an error response; it gets
 * the check result at the check, and its item at the upload. The download and the delete of a list with unknown invoker
 * keys have 1 more field in their response, {@value #KEYS_FIELD}, which names the unknown invoker keys of the request:
 * the HTTP client sent them, and they are no value of a file. The read and the delete of 1 unknown invoker key give the
 * same error without that field. The refusal of a delete for an invoker in use has the same field, with the invoker keys
 * in use of the request, also for the delete of 1 invoker. The error of a change that breaks the check has the more
 * field {@value #ERRORS_FIELD}, with 1 item for each error: its JSONPath, its code and its fixed message, and never a
 * value of the body.
 */
public enum InvokerError {

	/**
	 * The body is larger than the limit of the setting {@value InvokerConfig#MAX_SIZE_MB}. The code and the text are
	 * those of the check error of a file above the limit, so the 2 never differ.
	 */
	INVOKER_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, CheckErrorCode.INVOKER_TOO_LARGE.code(),
			CheckErrorCode.INVOKER_TOO_LARGE.message()),

	/** The media type of the body is not {@code application/xml} or {@code text/xml}. */
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be an XML file with the media type application/xml or text/xml."),

	/** The media type of the body of a change is not {@code application/json}. */
	CHANGE_NOT_JSON(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be the JSON form of an invoker with the media type application/json."),

	/** The media type of the body of a change of 1 operation is not {@code application/json}. */
	OPERATION_NOT_JSON(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be the JSON form of an operation with the media type application/json."),

	/**
	 * The media type of the body of a {@code PATCH} request is neither {@code application/merge-patch+json} nor
	 * {@code application/json}.
	 */
	PATCH_NOT_JSON(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be a JSON merge patch with the media type application/merge-patch+json or"
					+ " application/json."),

	/**
	 * The request of an upload is larger than the limit of the request. It has the code of {@link #ZIP_TOO_LARGE},
	 * and the 2 differ in their text, because each text names the limit that the upload broke.
	 */
	UPLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "upload-too-large",
			"The upload is larger than " + MultipartConfig.MAX_REQUEST_MB + " MB."),

	/** The entries of the ZIP file of an upload unpack to more bytes than the limit. */
	ZIP_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "upload-too-large",
			"The entries of the ZIP file are larger than " + InvokerConfig.MAX_ZIP_UNPACKED_MB + " MB when unpacked."),

	/** An upload, or its ZIP file, has no invoker file, or more files than the limit. */
	INVOKER_FILE_COUNT(HttpStatus.BAD_REQUEST, "invoker-file-count",
			"An upload has 1 to " + InvokerConfig.MAX_UPLOAD_FILES + " invoker files."),

	/**
	 * A part of an upload is not a file. It has the code of {@link #UPLOAD_ZIP_MIX}, and the 2 differ in their text,
	 * because each text names the rule that the upload broke.
	 */
	UPLOAD_FILE_MIX(HttpStatus.BAD_REQUEST, "upload-file-mix", "Each part of an upload is an invoker file."),

	/** An upload has an XML file and a ZIP file, or 2 ZIP files. */
	UPLOAD_ZIP_MIX(HttpStatus.BAD_REQUEST, "upload-file-mix",
			"An upload has XML files or 1 ZIP file, not both and not 2 ZIP files."),

	/**
	 * The ZIP file of an upload is damaged or encrypted, or the part with the file name of a ZIP file is no ZIP file.
	 * Core also cannot read a ZIP file in a form that the reader of the JDK does not support.
	 */
	ZIP_UNREADABLE(HttpStatus.BAD_REQUEST, "zip-unreadable",
			"The ZIP file cannot be read. It is damaged, it is encrypted, or it is not a ZIP file."),

	/** The request on the path of the upload and of the make is not a multipart request and not JSON. */
	UPLOAD_NOT_MULTIPART(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"An upload must be a multipart request with the media type multipart/form-data, and a make must have the"
					+ " media type application/json."),

	/** The check ended with an unexpected error. */
	CHECK_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "check-failed", "The check of the invoker file failed."),

	/**
	 * No invoker of the OpenCelium user has the invoker key, or a download or a delete of a list names invoker keys
	 * that no invoker of the OpenCelium user has. An invoker key that no invoker has and the key of the invoker of
	 * another owner give this same response, so that the response does not show that the invoker exists.
	 */
	INVOKER_NOT_FOUND(HttpStatus.NOT_FOUND, "invoker-not-found", "No invoker of the OpenCelium user has this key."),

	/**
	 * The body of a change is not 1 JSON object: it is not JSON, it is another JSON value, it repeats a field, or it has
	 * text after the JSON value.
	 */
	INVALID_CHANGE_BODY(HttpStatus.BAD_REQUEST, "invalid-change-body",
			"The body of a change must be 1 JSON object, the JSON form of an invoker."),

	/**
	 * The body of a change of 1 operation is not 1 JSON object. It has the code of {@link #INVALID_CHANGE_BODY}, and the
	 * 2 differ in their text, because each text names the body that the change needs.
	 */
	INVALID_OPERATION_BODY(HttpStatus.BAD_REQUEST, "invalid-change-body",
			"The body of a change of 1 operation must be 1 JSON object, the JSON form of an operation."),

	/**
	 * The body of a {@code PATCH} request is not 1 JSON object, it has another field than the name, the description, the
	 * hint, the license and the tags, or it has {@code null} for the name. It has the code of
	 * {@link #INVALID_CHANGE_BODY}, and the 2 differ in their text, because each text names the body that the change
	 * needs.
	 */
	INVALID_PATCH_BODY(HttpStatus.BAD_REQUEST, "invalid-change-body",
			"The body of a PATCH request must be 1 JSON object with only these fields: name, description, hint,"
					+ " license and tags. The name cannot be null."),

	/**
	 * The body of a make is not 1 JSON object. It has the code of {@link #INVALID_CHANGE_BODY}, because a make takes
	 * the same body as a change of the full invoker, and the 2 differ in their text, because each text names the
	 * request.
	 */
	INVALID_MAKE_BODY(HttpStatus.BAD_REQUEST, "invalid-change-body",
			"The body of a make must be 1 JSON object, the JSON form of an invoker."),

	/**
	 * The body of a change of 1 operation has another operation ID than the path. A change of 1 operation keeps the
	 * operation ID.
	 */
	OPERATION_ID_MISMATCH(HttpStatus.BAD_REQUEST, "operation-id-mismatch",
			"The operation ID in the body must be the operation ID in the path."),

	/**
	 * No operation of the invoker has the operation ID of the path. The ID of an authentication step is no operation ID
	 * either, because an authentication step changes only with the full invoker.
	 */
	OPERATION_NOT_FOUND(HttpStatus.NOT_FOUND, "operation-not-found",
			"The invoker has no operation with this operation ID."),

	/**
	 * The invoker that a change gives breaks the structure or a rule of the invoker format. The field
	 * {@value ERRORS_FIELD} lists each error with the JSONPath of its part in the JSON form of the full invoker, its code
	 * and its fixed message.
	 */
	INVALID_INVOKER(HttpStatus.BAD_REQUEST, "invalid-invoker",
			"The invoker breaks the invoker format. The field errors lists each error with the JSONPath of its part."),

	/**
	 * A change gives the invoker name of another invoker of the owner. The comparison is not case-sensitive, and a
	 * change of only the case of the name of the same invoker is no conflict.
	 */
	INVOKER_NAME_IN_USE(HttpStatus.CONFLICT, "invoker-name-in-use",
			"Another invoker of the owner has this invoker name. The comparison is not case-sensitive."),

	/**
	 * The delete of 1 invoker or of a list names an invoker that a resource of the current tenant uses, for example a
	 * connector, and the sender may delete each invoker of the request. The field {@value #KEYS_FIELD} names each invoker
	 * key of the request that a resource uses. The text and the field name no resource, because the resource can belong
	 * to another OpenCelium user. Core deleted no invoker of the request.
	 */
	INVOKER_IN_USE(HttpStatus.CONFLICT, "invoker-in-use",
			"A resource uses an invoker of the request, so core deleted no invoker. The field keys names each invoker"
					+ " in use."),

	/**
	 * The header {@code If-Match} of a change is not the revision number of the invoker: another revision number, a
	 * weak entity tag, or an entity tag that is no revision number. Another write changed the invoker, or the header is
	 * wrong. The invoker is not changed.
	 */
	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the invoker. Read the invoker again."),

	/** A change has no header {@code If-Match}, or the header is {@code *}. */
	REVISION_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "revision-required",
			"A change needs the header If-Match with the revision number that the HTTP client read. The value * is not"
					+ " permitted."),

	/**
	 * A change ended with an unexpected error. The text says nothing of the cause, because the
	 * text of an exception can hold a value of the body. The change can be kept or not, so the HTTP client reads the
	 * invoker again.
	 */
	CHANGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "change-failed",
			"The change of the invoker failed. Read the invoker again to see whether core kept the change."),

	/**
	 * A make ended with an unexpected error. The text says nothing of the cause, because the text of an exception can
	 * hold a value of the body. The new invoker can be kept or not, so the HTTP client reads the list of the invokers.
	 */
	MAKE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "make-failed",
			"The make of the invoker failed. Read the list of the invokers to see whether core kept the invoker."),

	/** The body of a download is {@code {"all": true}}, and the OpenCelium user has no invoker. */
	NO_INVOKERS(HttpStatus.NOT_FOUND, "no-invokers", "The OpenCelium user has no invoker."),

	/**
	 * The body of a download is neither {@code {"keys": ["<invoker key>", ...]}} with 1 to
	 * {@value InvokerConfig#MAX_DOWNLOAD_KEYS} invoker keys nor {@code {"all": true}}, for example because it is not
	 * JSON, it has another field, or it has no invoker key or more than {@value InvokerConfig#MAX_DOWNLOAD_KEYS}.
	 */
	INVALID_DOWNLOAD_REQUEST(HttpStatus.BAD_REQUEST, "invalid-download-request",
			"The body of a download must be {\"keys\": [\"<invoker key>\", ...]} with 1 to "
					+ InvokerConfig.MAX_DOWNLOAD_KEYS + " invoker keys, or {\"all\": true}."),

	/**
	 * The body of a delete of a list is not {@code {"keys": ["<invoker key>", ...]}} with 1 to
	 * {@value InvokerConfig#MAX_DELETE_KEYS} invoker keys, for example because it is not JSON, it has another field,
	 * or it has no invoker key or more than {@value InvokerConfig#MAX_DELETE_KEYS}.
	 */
	INVALID_DELETE_REQUEST(HttpStatus.BAD_REQUEST, "invalid-delete-request",
			"The body of a delete must be {\"keys\": [\"<invoker key>\", ...]} with 1 to "
					+ InvokerConfig.MAX_DELETE_KEYS + " invoker keys."),

	/**
	 * The body of a change of 1 ACL entry is neither {@code {"user": "<username or email>", "level": "<access level>"}}
	 * nor {@code {"everyone": true, "level": "<access level>"}}: it is not JSON, it has another field or a field 2 times,
	 * the user is empty, the access level is not {@code view}, {@code edit}, {@code delete}, {@code admin} or
	 * {@code none}, or the access level for {@code everyone} is {@code admin}.
	 */
	INVALID_ACCESS_REQUEST(HttpStatus.BAD_REQUEST, "invalid-access-request",
			"The body of an access change must be {\"user\": \"<username or email>\", \"level\": \"<level>\"} or"
					+ " {\"everyone\": true, \"level\": \"<level>\"}. The level is view, edit, delete, admin or none,"
					+ " and admin is for a user only."),

	/**
	 * No OpenCelium user of the tenant has the text of an ACL entry as its username or its email. The text is the same
	 * for each text, so that it does not repeat the text of the request.
	 */
	UNKNOWN_USER(HttpStatus.BAD_REQUEST, "unknown-user",
			"No OpenCelium user of the tenant has this username or this email."),

	/**
	 * The text of an ACL entry is the username of 1 OpenCelium user and the email of another, so core cannot tell which
	 * of the 2 the request means.
	 */
	AMBIGUOUS_USER(HttpStatus.BAD_REQUEST, "ambiguous-user",
			"This text is the username of 1 OpenCelium user and the email of another."),

	/** The ACL entry names the owner of the invoker, who has the access level admin that no ACL entry changes. */
	OWNER_ACCESS_ENTRY(HttpStatus.BAD_REQUEST, "owner-access-entry",
			"The owner of an invoker has the access level admin. No ACL entry changes it."),

	/**
	 * Other uploads of the owner with the same invoker name ran at the same time, and each try of 1 file met one of
	 * them: a name that another upload kept, or a replace that another upload made first. The invokers of the files
	 * before that file stay.
	 */
	INVOKER_NAME_CONFLICT(HttpStatus.CONFLICT, "invoker-name-conflict",
			"Other uploads with the same invoker name ran at the same time, so the upload stopped at 1 file."
					+ " The invokers of the files before it are kept."),

	/** The upload ended with an unexpected error. */
	UPLOAD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "upload-failed", "The upload of the invoker files failed."),

	/**
	 * The download ended with an unexpected error before the first byte of the response, for example because core
	 * cannot read a stored invoker. A download that fails after the first byte has no error response.
	 */
	DOWNLOAD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "download-failed", "The download of the invoker files failed.");

	public static final String CODE_FIELD = "code";

	public static final String KEYS_FIELD = "keys";

	public static final String ERRORS_FIELD = "errors";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	InvokerError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** The response with a new problem detail: a problem detail is mutable, so no response shares one. */
	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #KEYS_FIELD}.
	 *
	 * @param keys the invoker keys of the request that the error names, each 1 time, in the order of the request: the
	 *             keys that no invoker of the OpenCelium user has, or the keys of the invokers in use
	 */
	public ResponseEntity<ProblemDetail> response(List<String> keys) {
		ProblemDetail problem = problem();
		problem.setProperty(KEYS_FIELD, keys);
		return ResponseEntity.status(status).body(problem);
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #ERRORS_FIELD}.
	 *
	 * @param errors the errors of the check of a change, in the order of the body
	 */
	public ResponseEntity<ProblemDetail> responseWithErrors(List<ErrorField> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, errors);
		return ResponseEntity.status(status).body(problem);
	}

	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
