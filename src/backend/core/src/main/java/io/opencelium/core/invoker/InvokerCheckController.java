package io.opencelium.core.invoker;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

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
	 * The JSON form of a check result: {@code errors} is only in the result of a file with errors.
	 *
	 * @param valid  {@code true} when the file has no error
	 * @param errors the errors of the file
	 */
	record CheckResponse(boolean valid, @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ErrorField> errors) {

		static CheckResponse of(CheckResult result) {
			return new CheckResponse(result.valid(), result.errors().stream().map(ErrorField::of).toList());
		}

	}

	/**
	 * @param line    the line number of the error, from 1
	 * @param path    the element path of the error; not in the JSON form when no element is open at the error
	 * @param code    the error code
	 * @param message the fixed message of the error code
	 */
	record ErrorField(int line, @JsonInclude(JsonInclude.Include.NON_NULL) String path, String code, String message) {

		static ErrorField of(CheckError error) {
			return new ErrorField(error.line(), error.path(), error.code().code(), error.code().message());
		}

	}

}
