package io.opencelium.core.invoker.check;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.ErrorField;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.WarningField;
import io.opencelium.core.invoker.shared.InvokerApiDocs;
import io.opencelium.core.invoker.shared.InvokerError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The check endpoint of an invoker file. The body of the request is the file, with the media type
 * {@code application/xml} or {@code text/xml}, and the response is the check result. A session JWT is sufficient.
 * <p>
 * The method reads the body itself, and not as a request body of Spring MVC: it must find the media type and the size
 * before it reads a byte. A body with another media type gets 415 without a read. A body larger than the limit gets
 * 413: at once when the header {@code Content-Length} gives a size above the limit, and else after a read of at most
 * 1 byte more than the limit, so a large body never fills the memory. A file with errors, and an unsafe file, get the
 * status code 200 and the check result.
 */
@RestController
@Tag(name = "Invoker check", description = "The check of an invoker file against the invoker format, without a"
		+ " save. An old invoker file is converted first, and the result is about the converted invoker.")
class InvokerCheckController {

	static final String PATH = ApiPath.PREFIX + "/invokers/check";

	private static final Log log = LogFactory.getLog(InvokerCheckController.class);

	private final InvokerCheckService checks;

	InvokerCheckController(InvokerCheckService checks) {
		this.checks = checks;
	}

	/**
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, the invoker file
	 */
	@InUserLine
	@PostMapping(PATH)
	@Operation(summary = "Check an invoker file",
			description = "The body is an invoker file. A file with errors, and an unsafe file, get the status code"
					+ " 200 and the check result with the errors. Core saves nothing.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The invoker file, at most the size of the setting " + InvokerConfig.MAX_SIZE_MB
							+ " in MB.",
					content = { @Content(mediaType = MediaType.APPLICATION_XML_VALUE,
							schema = @Schema(type = "string", format = "binary", description = "An invoker file.")),
							@Content(mediaType = MediaType.TEXT_XML_VALUE, schema = @Schema(type = "string",
									format = "binary", description = "An invoker file.")) }))
	@ApiResponse(responseCode = "200", description = "The check result.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = CheckResponse.class)))
	@ApiResponse(responseCode = "413", description = "invoker-too-large: the body is larger than the setting "
			+ InvokerConfig.MAX_SIZE_MB + ".")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not application/xml or"
			+ " text/xml.")
	@ApiResponse(responseCode = "500", description = "check-failed: the check ended with an unexpected error.")
	@ApiResponse(responseCode = "503", description = InvokerError.BUSY_TEXT)
	public ResponseEntity<?> check(
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		if (!isXml(contentType)) {
			return InvokerError.UNSUPPORTED_MEDIA_TYPE.response();
		}
		long limit = checks.maxFileBytes();
		if (contentLength != null && contentLength > limit) {
			return InvokerError.INVOKER_TOO_LARGE.response();
		}
		byte[] file = body.readNBytes(Math.toIntExact(limit + 1));
		if (file.length > limit) {
			return InvokerError.INVOKER_TOO_LARGE.response();
		}
		return ResponseEntity.ok(CheckResponse.of(checks.check(file)));
	}

	/**
	 * An unexpected error of the check. The log line and the response name no value of the file, because the text of an
	 * exception can hold one: the log line holds only the class of the exception.
	 */
	@ExceptionHandler({ RuntimeException.class, IOException.class })
	ResponseEntity<ProblemDetail> checkFailed(Exception failure) {
		log.error("The check of an invoker file failed with an exception of the class " + failure.getClass().getName()
				+ ".");
		return InvokerError.CHECK_FAILED.response();
	}

	/** A media type with a parameter, for example a character set, is also XML. A media type that is not valid is not. */
	private static boolean isXml(String contentType) {
		try {
			MediaType type = contentType == null ? null : MediaType.parseMediaType(contentType);
			return MediaType.APPLICATION_XML.equalsTypeAndSubtype(type) || MediaType.TEXT_XML.equalsTypeAndSubtype(type);
		}
		catch (InvalidMediaTypeException ex) {
			return false;
		}
	}

	/**
	 * The JSON form of a check result: {@code invoker} is only in the result of a valid file, {@code errors} is only in
	 * the result of a file with errors, {@code converted} is only in the result of an old invoker file that core
	 * converted, and {@code warnings} is only in the result of a converted file that has conversion warnings.
	 *
	 * @param valid     {@code true} when the file has no error
	 * @param converted {@code true} when the file is an old invoker file and the result is about its converted invoker
	 * @param invoker   the JSON form of the invoker
	 * @param warnings  the conversion warnings
	 * @param errors    the errors of the file
	 */
	@Schema(name = "InvokerCheckResult", description = "The check result of an invoker file.")
	record CheckResponse(@Schema(description = "True when the file has no error.") boolean valid,
			@Schema(description = "Only for an old invoker file: true, and the result is about its converted"
					+ " invoker.") @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean converted,
			@Schema(description = "Only for a valid file: the JSON form of the invoker.",
					implementation = InvokerApiDocs.InvokerForm.class)
			@JsonInclude(JsonInclude.Include.NON_NULL) Map<String, Object> invoker,
			@Schema(description = "Only for a converted file with changes: the conversion warnings.")
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<WarningField> warnings,
			@Schema(description = "Only for a file with errors: the errors of the file.")
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<ErrorField> errors) {

		static CheckResponse of(CheckResult result) {
			Map<String, Object> invoker = result.valid() ? InvokerJsonForm.of(result.invoker()) : null;
			return new CheckResponse(result.valid(), result.converted(), invoker,
					result.warnings().stream().map(WarningField::of).toList(),
					result.errors().stream().map(ErrorField::of).toList());
		}

		/**
		 * Without the JSON form and the errors: Spring writes the body of a response to the log at the level DEBUG, and
		 * the JSON form holds the values of the file, which can be credentials.
		 */
		@Override
		public String toString() {
			return "CheckResponse[valid=" + valid + ", converted=" + converted + ", invoker="
					+ (invoker == null ? "absent" : "present") + ", warnings=" + warnings.size() + ", errors="
					+ errors.size() + "]";
		}

	}

}
