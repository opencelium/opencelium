package io.opencelium.core.dispatch.startdata;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.springframework.data.mapping.MappingException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.transport.RunStartData;

/// Compressed, because 1 database document has a limit of 16 MB: a body of 10 MB can need 60 MB as a text, but in the
/// worst measured case less than 15 MB after the compression.
final class StartDataForm {

	/// Keeps no names after the read, because the next start data can belong to another tenant.
	private static final JsonMapper JSON = JsonMapper
		.builder(JsonFactory.builder().disable(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES).build())
		.build();

	private StartDataForm() {
	}

	static byte[] write(RunStartData startData) {
		ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		try (OutputStream json = new GZIPOutputStream(compressed)) {
			JSON.writeValue(json, startData);
		}
		catch (IOException | JacksonException failure) {
			// No cause: the text of the exception can hold a value of the call.
			throw new IllegalStateException("The start data of a run cannot be written as JSON.");
		}
		return compressed.toByteArray();
	}

	static RunStartData read(byte[] compressed) {
		try (InputStream json = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
			return JSON.readValue(json, RunStartData.class);
		}
		catch (IOException | JacksonException failure) {
			throw new MappingException("The start data of a run does not have its form ("
					+ failure.getClass().getSimpleName() + ").");
		}
	}

}
