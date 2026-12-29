package io.opencelium.core.trigger.schedule;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

final class BodyReader {

	static final int MAX_BYTES = 64 * 1024;

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	private static final TypeReference<Map<String, @Nullable Object>> OBJECT = new TypeReference<>() {
	};

	private BodyReader() {
	}

	static BodyResult readRequest(@Nullable String mediaType, InputStream body) throws IOException {
		if (!isJson(mediaType)) {
			return new BodyResult.Refused(ScheduleError.UNSUPPORTED_MEDIA_TYPE);
		}
		byte[] json = body.readNBytes(MAX_BYTES + 1);
		if (json.length > MAX_BYTES) {
			return new BodyResult.Refused(ScheduleError.BODY_TOO_LARGE);
		}
		try {
			Map<String, @Nullable Object> fields = JSON.readValue(json, OBJECT);
			return fields == null ? new BodyResult.Refused(ScheduleError.INVALID_BODY) : new BodyResult.Read(fields);
		}
		catch (JacksonException notOneJsonObject) {
			return new BodyResult.Refused(ScheduleError.INVALID_BODY);
		}
	}

	private static boolean isJson(@Nullable String mediaType) {
		try {
			return mediaType != null
					&& MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(mediaType));
		}
		catch (InvalidMediaTypeException notAMediaType) {
			return false;
		}
	}

}
