package io.opencelium.core.workflow.shared;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import tools.jackson.core.type.TypeReference;

/**
 * An endpoint must give the body to this class as a stream, never as bytes or an object: Spring writes a body that it
 * reads for an endpoint to the log, at the level DEBUG too, and a value of the body can be a credential.
 */
public final class BodyReader {

	public static final String JSON_PATCH = "application/json-patch+json";

	private static final MediaType JSON_PATCH_TYPE = MediaType.parseMediaType(JSON_PATCH);

	private static final TypeReference<List<Object>> ARRAY = new TypeReference<>() {
	};

	private BodyReader() {
	}

	public static BodyResult readRequest(String contentType, Long contentLength, InputStream body) throws IOException {
		return readRequest(contentType, contentLength, body, WorkflowBody.MAX_BYTES);
	}

	public static BodyResult readRequest(@Nullable String contentType, @Nullable Long contentLength, InputStream body,
			int maxBytes) throws IOException {
		if (!hasMediaType(MediaType.APPLICATION_JSON, contentType)) {
			return new BodyResult.Refused(WorkflowError.UNSUPPORTED_MEDIA_TYPE);
		}
		Optional<byte[]> json = readToTheLimit(contentLength, body, maxBytes);
		if (json.isEmpty()) {
			return new BodyResult.Refused(WorkflowError.BODY_TOO_LARGE);
		}
		return WorkflowBody.parse(json.get()).<BodyResult>map(BodyResult.Read::new)
			.orElseGet(() -> new BodyResult.Refused(WorkflowError.INVALID_WORKFLOW_BODY));
	}

	public static PatchBodyResult readPatch(String contentType, Long contentLength, InputStream body)
			throws IOException {
		if (!hasMediaType(JSON_PATCH_TYPE, contentType)) {
			return new PatchBodyResult.Refused(WorkflowError.UNSUPPORTED_MEDIA_TYPE);
		}
		Optional<byte[]> json = readToTheLimit(contentLength, body, WorkflowBody.MAX_BYTES);
		if (json.isEmpty()) {
			return new PatchBodyResult.Refused(WorkflowError.BODY_TOO_LARGE);
		}
		return StrictJson.read(json.get(), ARRAY).<PatchBodyResult>map(PatchBodyResult.Read::new)
			.orElseGet(() -> new PatchBodyResult.Refused(WorkflowError.INVALID_PATCH_BODY));
	}

	private static Optional<byte[]> readToTheLimit(@Nullable Long contentLength, InputStream body, int maxBytes)
			throws IOException {
		if (contentLength != null && contentLength > maxBytes) {
			return Optional.empty();
		}
		byte[] bytes = body.readNBytes(maxBytes + 1);
		return bytes.length > maxBytes ? Optional.empty() : Optional.of(bytes);
	}

	private static boolean hasMediaType(MediaType expected, @Nullable String contentType) {
		try {
			return contentType != null && expected.equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
		}
		catch (InvalidMediaTypeException notAMediaType) {
			return false;
		}
	}

}
