package io.opencelium.execution.engine.intake;

import java.io.IOException;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.opencelium.common.transport.ReportedError;

/// The errors of 1 node in the working file, as JSON. The caller encrypts them, because a message can name a value of a
/// filter. No exception of the JSON library is kept, for the same reason.
final class SavedErrors {

	private static final ObjectMapper JSON = new ObjectMapper();

	private SavedErrors() {
	}

	static byte[] bytesOf(List<ReportedError> errors) {
		try {
			return JSON.writeValueAsBytes(errors);
		}
		catch (JsonProcessingException _) {
			throw new IllegalStateException("The errors of a node were not written.");
		}
	}

	static List<ReportedError> errorsOf(byte[] bytes) {
		try {
			return List.of(JSON.readValue(bytes, ReportedError[].class));
		}
		catch (IOException _) {
			throw new IllegalStateException("The errors of a node were not read.");
		}
	}

}
