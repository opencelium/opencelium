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
 * Reads the JSON body of a request to a global variable. An endpoint gives the stream of the body to this class and
 * does not take the body as an argument of Spring MVC: Spring writes each argument to the log at the level TRACE, also
 * the bytes of a body, and the body holds the value of a global variable.
 */
public final class BodyReader {

	/** The largest body of a request in bytes: 64 KB. */
	public static final int MAX_BYTES = 64 * 1024;

	/** The largest number of levels that the JSON parser reads. It is far above the limit of a value. */
	public static final int MAX_PARSER_LEVELS = 500;

	/**
	 * The limits of the JSON parser. They are set here, so that a new version of the parser does not change them. A key
	 * and a number have no limit below the size of the body, so that the rules of the fields examine each of them and
	 * the response can name the field.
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

	/**
	 * Reads the body of a request with the media type {@code application/json} and at most {@value #MAX_BYTES} bytes.
	 * The read stops after 1 byte more than the limit, so a large body never fills the memory.
	 *
	 * @param mediaType the header {@code Content-Type}; {@code null} for a request without it
	 * @param body      the body of the request
	 * @return the body, or the error of a body that core refuses
	 * @throws IOException when the connection to the HTTP client fails during the read
	 */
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

	/**
	 * Reads a body strictly: a key that occurs 2 times in 1 JSON object refuses the full body, at each depth, because a
	 * reader that keeps only the last value loses a part of a value without a message. The text of the parser can quote
	 * a part of the body, so it goes to no caller and to no log line.
	 *
	 * @param body the bytes of the body of a request
	 * @return the body; nothing when the bytes are not exactly 1 JSON object, when an object in it repeats a key, or
	 *         when it has more than {@value #MAX_PARSER_LEVELS} levels
	 */
	static Optional<GlobalVariableBody> read(byte[] body) {
		try {
			return Optional.ofNullable(JSON.readValue(body, OBJECT)).map(GlobalVariableBody::new);
		}
		catch (JacksonException notOneJsonObject) {
			return Optional.empty();
		}
	}

	/** A media type with a parameter, for example a character set, is also JSON. An invalid media type is not. */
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
