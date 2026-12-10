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

import io.opencelium.core.config.ApiPath;
import io.opencelium.core.invoker.CheckResult;
import io.opencelium.core.invoker.ErrorField;
import io.opencelium.core.invoker.InvokerError;
import io.opencelium.core.invoker.WarningField;
import io.opencelium.core.invoker.json.InvokerJsonForm;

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
class InvokerCheckController {

	static final String PATH = ApiPath.PREFIX + "/invokers/check";

	private static final Log log = LogFactory.getLog(InvokerCheckController.class);

	private final InvokerCheckService checks;

	InvokerCheckController(InvokerCheckService checks) {
		this.checks = checks;
	}

	/**
	 * @param headers the headers of the request: the media type and the length of the body
	 * @param body    the body of the request, the invoker file
	 */
	@PostMapping(PATH)
	public ResponseEntity<?> check(@RequestHeader HttpHeaders headers, InputStream body) throws IOException {
		if (!isXml(headers)) {
			return InvokerError.UNSUPPORTED_MEDIA_TYPE.response();
		}
		long limit = checks.maxFileBytes();
		if (headers.getContentLength() > limit) {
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
	private static boolean isXml(HttpHeaders headers) {
		try {
			MediaType type = headers.getContentType();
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
	record CheckResponse(boolean valid, @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean converted,
			@JsonInclude(JsonInclude.Include.NON_NULL) Map<String, Object> invoker,
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<WarningField> warnings,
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
