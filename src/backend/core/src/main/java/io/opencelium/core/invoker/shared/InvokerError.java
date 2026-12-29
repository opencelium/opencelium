package io.opencelium.core.invoker.shared;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.config.MultipartConfig;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.ErrorField;
import io.opencelium.core.invoker.model.InvokerConfig;

/** The texts are fixed: a response must not repeat a value of a file, which can be a credential. */
public enum InvokerError {

	INVOKER_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, CheckErrorCode.INVOKER_TOO_LARGE.code(),
			CheckErrorCode.INVOKER_TOO_LARGE.message()),

	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be an XML file with the media type application/xml or text/xml."),

	CHANGE_NOT_JSON(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be the JSON form of an invoker with the media type application/json."),

	OPERATION_NOT_JSON(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be the JSON form of an operation with the media type application/json."),

	PATCH_NOT_JSON(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be a JSON merge patch with the media type application/merge-patch+json or"
					+ " application/json."),

	UPLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "upload-too-large",
			"The upload is larger than " + MultipartConfig.MAX_REQUEST_MB + " MB."),

	ZIP_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "upload-too-large",
			"The entries of the ZIP file are larger than " + InvokerConfig.MAX_ZIP_UNPACKED_MB + " MB when unpacked."),

	INVOKER_FILE_COUNT(HttpStatus.BAD_REQUEST, "invoker-file-count",
			"An upload has 1 to " + InvokerConfig.MAX_UPLOAD_FILES + " invoker files."),

	UPLOAD_FILE_MIX(HttpStatus.BAD_REQUEST, "upload-file-mix", "Each part of an upload is an invoker file."),

	UPLOAD_ZIP_MIX(HttpStatus.BAD_REQUEST, "upload-file-mix",
			"An upload has XML files or 1 ZIP file, not both and not 2 ZIP files."),

	ZIP_UNREADABLE(HttpStatus.BAD_REQUEST, "zip-unreadable",
			"The ZIP file cannot be read. It is damaged, it is encrypted, or it is not a ZIP file."),

	UPLOAD_NOT_MULTIPART(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"An upload must be a multipart request with the media type multipart/form-data, and a make must have the"
					+ " media type application/json."),

	INVOKERS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "invokers-busy",
			"Core still works on another invoker request of this user. Core kept nothing. Try again later."),

	CHECK_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "check-failed", "The check of the invoker file failed."),

	/** 1 response for an unknown key and for no access: it must not show that the invoker exists. */
	INVOKER_NOT_FOUND(HttpStatus.NOT_FOUND, "invoker-not-found", "No invoker of the OpenCelium user has this key."),

	INVALID_CHANGE_BODY(HttpStatus.BAD_REQUEST, "invalid-change-body",
			"The body of a change must be 1 JSON object, the JSON form of an invoker."),

	INVALID_OPERATION_BODY(HttpStatus.BAD_REQUEST, "invalid-change-body",
			"The body of a change of 1 operation must be 1 JSON object, the JSON form of an operation."),

	INVALID_PATCH_BODY(HttpStatus.BAD_REQUEST, "invalid-change-body",
			"The body of a PATCH request must be 1 JSON object with only these fields: name, description, hint,"
					+ " license and tags. The name cannot be null."),

	INVALID_MAKE_BODY(HttpStatus.BAD_REQUEST, "invalid-change-body",
			"The body of a make must be 1 JSON object, the JSON form of an invoker."),

	OPERATION_ID_MISMATCH(HttpStatus.BAD_REQUEST, "operation-id-mismatch",
			"The operation ID in the body must be the operation ID in the path."),

	OPERATION_NOT_FOUND(HttpStatus.NOT_FOUND, "operation-not-found",
			"The invoker has no operation with this operation ID."),

	INVALID_INVOKER(HttpStatus.BAD_REQUEST, "invalid-invoker",
			"The invoker breaks the invoker format. The field errors lists each error with the JSONPath of its part."),

	INVOKER_NAME_IN_USE(HttpStatus.CONFLICT, "invoker-name-in-use",
			"Another invoker of the owner has this invoker name. The comparison is not case-sensitive."),

	INVOKER_IN_USE(HttpStatus.CONFLICT, "invoker-in-use",
			"A resource uses an invoker of the request, so core deleted no invoker. The field keys names each invoker"
					+ " in use."),

	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the invoker. Read the invoker again."),

	REVISION_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "revision-required",
			"A change needs the header If-Match with the revision number that the HTTP client read. The value * is not"
					+ " permitted."),

	CHANGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "change-failed",
			"The change of the invoker failed. Read the invoker again to see whether core kept the change."),

	MAKE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "make-failed",
			"The make of the invoker failed. Read the list of the invokers to see whether core kept the invoker."),

	NO_INVOKERS(HttpStatus.NOT_FOUND, "no-invokers", "The OpenCelium user has no invoker."),

	INVALID_DOWNLOAD_REQUEST(HttpStatus.BAD_REQUEST, "invalid-download-request",
			"The body of a download must be {\"keys\": [\"<invoker key>\", ...]} with 1 to "
					+ InvokerConfig.MAX_DOWNLOAD_KEYS + " invoker keys, or {\"all\": true}."),

	INVALID_DELETE_REQUEST(HttpStatus.BAD_REQUEST, "invalid-delete-request",
			"The body of a delete must be {\"keys\": [\"<invoker key>\", ...]} with 1 to "
					+ InvokerConfig.MAX_DELETE_KEYS + " invoker keys."),

	INVOKER_NAME_CONFLICT(HttpStatus.CONFLICT, "invoker-name-conflict",
			"Other requests changed the invoker that a file replaces at the same time, so the upload stopped at 1 file."
					+ " The invokers of the files before it are kept."),

	UPLOAD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "upload-failed", "The upload of the invoker files failed."),

	DOWNLOAD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "download-failed", "The download of the invoker files failed.");

	public static final String BUSY_TEXT = "invokers-busy: core handles only 1 invoker request at a time for each"
			+ " OpenCelium user: a list, a read, a check, an upload, a make, a change or a download. This request waited 5"
			+ " seconds for the end of another one, or too many requests of the user wait already. Core keeps nothing. Try"
			+ " again later.";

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

	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	public ResponseEntity<ProblemDetail> response(List<String> keys) {
		ProblemDetail problem = problem();
		problem.setProperty(KEYS_FIELD, keys);
		return ResponseEntity.status(status).body(problem);
	}

	public ResponseEntity<ProblemDetail> responseWithErrors(List<ErrorField> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, errors);
		return ResponseEntity.status(status).body(problem);
	}

	/** A problem detail is mutable, so each response gets its own. */
	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
