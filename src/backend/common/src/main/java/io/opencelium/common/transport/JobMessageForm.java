package io.opencelium.common.transport;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Optional;

/**
 * The JSON form of the data of a job message: 1 JSON text in UTF-8. It is the only writer and the only reader of this
 * form, for core and for the engine. The 2 operations use streams, so that no full JSON text must be in memory.
 */
public final class JobMessageForm {

	private JobMessageForm() {
	}

	/**
	 * Writes the JSON text and leaves the stream open.
	 *
	 * @throws IOException when the stream refuses the bytes
	 */
	public static void write(JobMessage message, OutputStream json) throws IOException {
		throw new UnsupportedOperationException();
	}

	/**
	 * Reads the JSON text to its end. Each number of a node keeps each of its digits, and each object of a node keeps the
	 * order of its keys.
	 *
	 * @return the job message; nothing when the text is not exactly 1 job message in this form, also when it has a field
	 *         that the form does not have
	 * @throws IOException when the stream gives no more bytes because of an error
	 */
	public static Optional<JobMessage> read(InputStream json) throws IOException {
		throw new UnsupportedOperationException();
	}

}
