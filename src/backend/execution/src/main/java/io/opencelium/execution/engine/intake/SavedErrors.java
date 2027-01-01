package io.opencelium.execution.engine.intake;

import java.io.IOException;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.execution.node.FailedPart;

/// The errors of 1 node in the working file, as JSON: the ones of its end, and the failed requests before that. The
/// caller encrypts them, because a message can name a value of a filter. No exception of the JSON library is kept, for
/// the same reason.
final class SavedErrors {

	private static final ObjectMapper JSON = new ObjectMapper();

	private SavedErrors() {
	}

	static byte[] bytesOf(List<ReportedError> errors) {
		return write(errors);
	}

	static byte[] bytesOfParts(List<FailedPart> parts) {
		return write(parts);
	}

	static List<ReportedError> errorsOf(byte[] bytes) {
		return read(bytes, ReportedError[].class);
	}

	static List<FailedPart> partsOf(byte[] bytes) {
		return read(bytes, FailedPart[].class);
	}

	private static byte[] write(List<?> errors) {
		try {
			return JSON.writeValueAsBytes(errors);
		}
		catch (JsonProcessingException _) {
			throw new IllegalStateException("The errors of a node were not written.");
		}
	}

	private static <T> List<T> read(byte[] bytes, Class<T[]> type) {
		try {
			return List.of(JSON.readValue(bytes, type));
		}
		catch (IOException _) {
			throw new IllegalStateException("The errors of a node were not read.");
		}
	}

}
