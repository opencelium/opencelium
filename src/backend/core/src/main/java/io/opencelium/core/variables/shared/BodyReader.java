package io.opencelium.core.variables.shared;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * An endpoint must give the body to this class as a stream, never as bytes or an object: Spring writes each argument of
 * an endpoint to the log at the level TRACE, and the body holds the value of a global variable.
 */
public final class BodyReader {

	public static final int MAX_BYTES = 64 * 1024;

	public static final int MAX_PARSER_LEVELS = 500;

	/**
	 * Set here, so that a new version of the parser does not change them. A key and a number have no limit below the
	 * size of the body, so that the rules of the fields examine each of them and the response can name the field.
	 */
	private static final StreamReadConstraints PARSER_LIMITS = StreamReadConstraints.builder()
		.maxNestingDepth(MAX_PARSER_LEVELS)
		.maxNameLength(MAX_BYTES)
		.maxNumberLength(MAX_BYTES)
		.build();

	private static final JsonMapper JSON = JsonMapper
		.builder(JsonFactory.builder().streamReadConstraints(PARSER_LIMITS).build())
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {
	};

	private BodyReader() {
	}

	public static BodyResult readRequest(String mediaType, InputStream body) throws IOException {
		if (!isJson(mediaType)) {
			return new BodyResult.Refused(GlobalVariableError.UNSUPPORTED_MEDIA_TYPE);
		}
		byte[] json = body.readNBytes(MAX_BYTES + 1);
		if (json.length > MAX_BYTES) {
			return new BodyResult.Refused(GlobalVariableError.BODY_TOO_LARGE);
		}
		return read(json).<BodyResult>map(BodyResult.Read::new)
			.orElseGet(() -> new BodyResult.Refused(GlobalVariableError.INVALID_BODY));
	}

	static Optional<GlobalVariableBody> read(byte[] body) {
		try {
			return Optional.ofNullable(JSON.readValue(body, OBJECT)).map(GlobalVariableBody::new);
		}
		catch (JacksonException notOneJsonObject) {
			// Without a cause and without a log line: the text of the parser can quote a part of the body.
			return Optional.empty();
		}
	}

	private static boolean isJson(String mediaType) {
		try {
			return mediaType != null
					&& MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(mediaType));
		}
		catch (InvalidMediaTypeException notAMediaType) {
			return false;
		}
	}

}
