package io.opencelium.core.auth.session;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A request whose body a filter read gives the bytes of the body from the start, through 1 stream or 1 reader, as the
 * servlet container does. A read listener of the stream gets the data at once and the end 1 time, after the last byte.
 */
class ReadBodyRequestTest {

	/** The array of the filter: the body and then bytes that are not part of it. */
	private static final byte[] ARRAY = "{\"a\": 1}XYZ".getBytes(StandardCharsets.US_ASCII);

	private static final int LENGTH = 8;

	@Test
	void getInputStreamGivesTheBytesOfTheBodyUpToItsLength() throws IOException {
		ServletInputStream stream = request().getInputStream();

		assertThat(stream.readAllBytes()).asString(StandardCharsets.US_ASCII).isEqualTo("{\"a\": 1}");
		assertThat(stream.isFinished()).as("the stream is at its end").isTrue();
		assertThat(stream.read()).as("a read after the end").isEqualTo(-1);
	}

	@Test
	void getInputStreamGivesTheSameStreamEachTime() throws IOException {
		ReadBodyRequest request = request();
		ServletInputStream first = request.getInputStream();
		assertThat(first.read()).as("the first byte").isEqualTo('{');

		ServletInputStream second = request.getInputStream();

		assertThat(second).isSameAs(first);
		assertThat(second.available()).as("the bytes after the first one").isEqualTo(LENGTH - 1);
	}

	@Test
	void getReaderGivesTheTextInTheEncodingOfTheRequest() throws IOException {
		byte[] latin1 = "{\"a\": \"é\"}".getBytes(StandardCharsets.ISO_8859_1);
		MockHttpServletRequest container = new MockHttpServletRequest();
		container.setCharacterEncoding(StandardCharsets.ISO_8859_1.name());

		BufferedReader reader = new ReadBodyRequest(container, latin1, latin1.length).getReader();

		assertThat(reader.readLine()).isEqualTo("{\"a\": \"é\"}");
	}

	@Test
	void getReaderUsesUtf8WhenTheRequestHasNoEncoding() throws IOException {
		byte[] utf8 = "{\"a\": \"é\"}".getBytes(StandardCharsets.UTF_8);

		BufferedReader reader = new ReadBodyRequest(new MockHttpServletRequest(), utf8, utf8.length).getReader();

		assertThat(reader.readLine()).isEqualTo("{\"a\": \"é\"}");
	}

	@Test
	void getReaderGivesTheSameReaderEachTime() throws IOException {
		ReadBodyRequest request = request();

		assertThat(request.getReader()).isSameAs(request.getReader());
	}

	@Test
	void getReaderThrowsUnsupportedEncodingExceptionWhenTheEncodingIsUnknown() {
		MockHttpServletRequest container = new MockHttpServletRequest();
		container.setCharacterEncoding("no-such-encoding");

		assertThatThrownBy(() -> new ReadBodyRequest(container, ARRAY, LENGTH).getReader())
			.isInstanceOf(UnsupportedEncodingException.class);
	}

	@Test
	void getReaderThrowsIllegalStateExceptionWhenTheStreamWasGiven() {
		ReadBodyRequest request = request();
		request.getInputStream();

		assertThatThrownBy(request::getReader).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void getInputStreamThrowsIllegalStateExceptionWhenTheReaderWasGiven() throws IOException {
		ReadBodyRequest request = request();
		request.getReader();

		assertThatThrownBy(request::getInputStream).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void setReadListenerGivesTheDataAndThenTheEndWhenTheListenerReadsTheBody() {
		ServletInputStream stream = request().getInputStream();
		RecordingListener listener = new RecordingListener(stream, true);

		stream.setReadListener(listener);

		assertThat(listener.events).containsExactly("data", "end");
		assertThat(listener.read).asString(StandardCharsets.US_ASCII).isEqualTo("{\"a\": 1}");
	}

	@Test
	void setReadListenerGivesTheEndOnlyAfterTheLastReadWhenTheListenerReadsLater() throws IOException {
		ServletInputStream stream = request().getInputStream();
		RecordingListener listener = new RecordingListener(stream, false);

		stream.setReadListener(listener);
		assertThat(listener.events).as("the events before the read").containsExactly("data");
		stream.readNBytes(LENGTH - 1);
		assertThat(listener.events).as("the events before the last byte").containsExactly("data");
		stream.read();

		assertThat(listener.events).as("the events after the last byte").containsExactly("data", "end");
	}

	@Test
	void setReadListenerGivesOnlyTheEndWhenTheBodyIsEmpty() {
		ServletInputStream stream = new ReadBodyRequest(new MockHttpServletRequest(), new byte[8], 0).getInputStream();
		RecordingListener listener = new RecordingListener(stream, true);

		stream.setReadListener(listener);

		assertThat(listener.events).containsExactly("end");
	}

	@Test
	void setReadListenerGivesAnErrorOfTheListenerToItsOnError() {
		ServletInputStream stream = request().getInputStream();
		List<Throwable> errors = new ArrayList<>();

		stream.setReadListener(new ReadListener() {

			@Override
			public void onDataAvailable() {
				throw new IllegalArgumentException("refused by the listener");
			}

			@Override
			public void onAllDataRead() {
			}

			@Override
			public void onError(Throwable error) {
				errors.add(error);
			}

		});

		assertThat(errors).singleElement().isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void setReadListenerThrowsIllegalStateExceptionWhenTheStreamHasAListener() {
		ServletInputStream stream = request().getInputStream();
		stream.setReadListener(new RecordingListener(stream, true));

		assertThatThrownBy(() -> stream.setReadListener(new RecordingListener(stream, true)))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void setReadListenerThrowsNullPointerExceptionWhenTheListenerIsNull() {
		ServletInputStream stream = request().getInputStream();

		assertThatNullPointerException().isThrownBy(() -> stream.setReadListener(null));
	}

	private static ReadBodyRequest request() {
		return new ReadBodyRequest(new MockHttpServletRequest(), ARRAY, LENGTH);
	}

	/** Writes down each event; with {@code readsAtOnce} it reads the whole body in {@code onDataAvailable}. */
	private static final class RecordingListener implements ReadListener {

		private final ServletInputStream stream;

		private final boolean readsAtOnce;

		private final List<String> events = new ArrayList<>();

		private byte[] read = new byte[0];

		RecordingListener(ServletInputStream stream, boolean readsAtOnce) {
			this.stream = stream;
			this.readsAtOnce = readsAtOnce;
		}

		@Override
		public void onDataAvailable() throws IOException {
			events.add("data");
			if (readsAtOnce) {
				read = stream.readAllBytes();
			}
		}

		@Override
		public void onAllDataRead() {
			events.add("end");
		}

		@Override
		public void onError(Throwable error) {
			events.add("error");
		}

	}

}
