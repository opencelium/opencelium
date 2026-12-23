package io.opencelium.core.workflow.shared;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import tools.jackson.core.type.TypeReference;

/**
 * Reads the body of a request with a workflow or with a JSON Patch of a workflow, up to the size limit of
 * {@link WorkflowBody}. An endpoint gives the stream of the body to this class and does not take the body as a request
 * body of Spring MVC: the limit of such a body is smaller than a workflow, and Spring writes each argument of an endpoint
 * to the log at the level TRACE, also the values of a body.
 */
public final class BodyReader {

	/** The media type of a JSON Patch (RFC 6902). */
	public static final String JSON_PATCH = "application/json-patch+json";

	private static final MediaType JSON_PATCH_TYPE = MediaType.parseMediaType(JSON_PATCH);

	private static final TypeReference<List<Object>> ARRAY = new TypeReference<>() {
	};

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
		if (!hasMediaType(MediaType.APPLICATION_JSON, contentType)) {
			return new BodyResult.Refused(WorkflowError.UNSUPPORTED_MEDIA_TYPE);
		}
		Optional<byte[]> json = readToTheLimit(contentLength, body);
		if (json.isEmpty()) {
			return new BodyResult.Refused(WorkflowError.BODY_TOO_LARGE);
		}
		return WorkflowBody.parse(json.get()).<BodyResult>map(BodyResult.Read::new)
			.orElseGet(() -> new BodyResult.Refused(WorkflowError.INVALID_WORKFLOW_BODY));
	}

	/**
	 * Reads a body with the media type {@value #JSON_PATCH}, with the size limit and the strict JSON reader of
	 * {@link #readRequest}. The body must be 1 JSON array. The method does not examine its elements.
	 *
	 * @param contentType   the header {@code Content-Type}; {@code null} for a request without it
	 * @param contentLength the header {@code Content-Length}; {@code null} for a body in chunks
	 * @param body          the body of the request
	 * @return the elements of the array, or the error of a body that core refuses
	 * @throws IOException when the connection to the HTTP client fails during the read
	 */
	public static PatchBodyResult readPatch(String contentType, Long contentLength, InputStream body)
			throws IOException {
		if (!hasMediaType(JSON_PATCH_TYPE, contentType)) {
			return new PatchBodyResult.Refused(WorkflowError.UNSUPPORTED_MEDIA_TYPE);
		}
		Optional<byte[]> json = readToTheLimit(contentLength, body);
		if (json.isEmpty()) {
			return new PatchBodyResult.Refused(WorkflowError.BODY_TOO_LARGE);
		}
		return StrictJson.read(json.get(), ARRAY).<PatchBodyResult>map(PatchBodyResult.Read::new)
			.orElseGet(() -> new PatchBodyResult.Refused(WorkflowError.INVALID_PATCH_BODY));
	}

	/** @return the bytes of the body; nothing for a body above the size limit */
	private static Optional<byte[]> readToTheLimit(Long contentLength, InputStream body) throws IOException {
		if (contentLength != null && contentLength > WorkflowBody.MAX_BYTES) {
			return Optional.empty();
		}
		byte[] bytes = body.readNBytes(WorkflowBody.MAX_BYTES + 1);
		return bytes.length > WorkflowBody.MAX_BYTES ? Optional.empty() : Optional.of(bytes);
	}

	/**
	 * A header with a parameter, for example a character set, also names the media type. A header that is no valid media
	 * type does not.
	 */
	private static boolean hasMediaType(MediaType expected, String contentType) {
		try {
			return contentType != null && expected.equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
		}
		catch (InvalidMediaTypeException notAMediaType) {
			return false;
		}
	}

}
