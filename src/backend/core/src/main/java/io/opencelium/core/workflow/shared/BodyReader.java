package io.opencelium.core.workflow.shared;

import java.io.IOException;
import java.io.InputStream;

import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

/**
 * Reads the body of a request with a workflow, up to the size limit of {@link WorkflowBody}. An endpoint gives the
 * stream of the body to this class and does not take the body as a request body of Spring MVC: the limit of such a body
 * is smaller than a workflow, and Spring writes each argument of an endpoint to the log at the level TRACE, also the
 * values of a body.
 */
public final class BodyReader {

	private BodyReader() {
	}

	/**
	 * Reads a body with the media type {@code application/json}. Core refuses a body above the size limit at once when
	 * the header {@code Content-Length} gives its size, and else after a read of 1 byte more than the limit, so a large
	 * body never fills the memory.
	 *
	 * @param contentType   the header {@code Content-Type}; {@code null} for a request without it
	 * @param contentLength the header {@code Content-Length}; {@code null} for a body in chunks
	 * @param body          the body of the request
	 * @return the body, or the error of a body that core refuses
	 * @throws IOException when the connection to the HTTP client fails during the read
	 */
	public static BodyResult readRequest(String contentType, Long contentLength, InputStream body) throws IOException {
		if (!isJson(contentType)) {
			return new BodyResult.Refused(WorkflowError.UNSUPPORTED_MEDIA_TYPE);
		}
		if (contentLength != null && contentLength > WorkflowBody.MAX_BYTES) {
			return new BodyResult.Refused(WorkflowError.BODY_TOO_LARGE);
		}
		byte[] json = body.readNBytes(WorkflowBody.MAX_BYTES + 1);
		if (json.length > WorkflowBody.MAX_BYTES) {
			return new BodyResult.Refused(WorkflowError.BODY_TOO_LARGE);
		}
		return WorkflowBody.parse(json).<BodyResult>map(BodyResult.Read::new)
			.orElseGet(() -> new BodyResult.Refused(WorkflowError.INVALID_WORKFLOW_BODY));
	}

	/** A media type with a parameter, for example a character set, is also JSON. A media type that is not valid is not. */
	private static boolean isJson(String contentType) {
		try {
			return contentType != null
					&& MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
		}
		catch (InvalidMediaTypeException notAMediaType) {
			return false;
		}
	}

}
