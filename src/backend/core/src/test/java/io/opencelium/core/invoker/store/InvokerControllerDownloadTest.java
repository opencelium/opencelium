package io.opencelium.core.invoker.store;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.invoker.upload.UploadReader;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * The download of a ZIP file reads the model of each invoker when it reaches its file, so a read can fail after the
 * first file is in the response. While the response holds the bytes only in its buffer, the download takes them back
 * and gives the error {@code download-failed}: the response has no header {@code Content-Disposition} and no byte of
 * the ZIP file. When the first bytes are out, the status code is out too, so the download ends with an
 * {@link IOException} with a fixed text and no cause, and the bytes that are out have no end record of a ZIP file, so
 * no ZIP reader takes them for a complete file. No text of the failure goes into the error, because the text of an
 * exception can hold a value of a file.
 */
@ExtendWith(MockitoExtension.class)
class InvokerControllerDownloadTest {

	/** The text of the error when the response has its status code already. */
	private static final String DOWNLOAD_STOPPED = "The download of the invoker files stopped.";

	/** The signature of the end record of the central directory of a ZIP file. */
	private static final byte[] ZIP_END_RECORD = { 0x50, 0x4B, 0x05, 0x06 };

	/** The signature of the local header of a ZIP entry, the first bytes of a ZIP file. */
	private static final byte[] ZIP_LOCAL_HEADER = { 0x50, 0x4B, 0x03, 0x04 };

	/** A buffer that holds the whole first file of the ZIP file, so nothing is out when the read fails. */
	private static final int LARGE_BUFFER = 1024 * 1024;

	private static final UserPrincipal OWNER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	@Mock
	UploadReader reader;

	@Mock
	InvokerService invokers;

	private final String marker = InvokerFiles.marker();

	private final MockHttpServletResponse response = new MockHttpServletResponse();

	private FailingSecondFile files;

	private InvokerController controller;

	@BeforeEach
	void downloadOfTwoInvokersWhoseSecondReadFails() {
		files = new FailingSecondFile(response, new IllegalArgumentException("Cannot read the invoker " + marker));
		given(invokers.download(any(), any())).willReturn(new InvokerDownload.Many(files));
		controller = new InvokerController(reader, invokers);
	}

	@Test
	void downloadGivesTheErrorDownloadFailedAndNoByteOfTheZipFileWhenAReadFailsBeforeTheResponseIsCommitted()
			throws IOException {
		response.setBufferSize(LARGE_BUFFER);

		ResponseEntity<?> result = controller.download(OWNER, twoKeys(), response);

		assertThat(files.bytesAtTheFailure).as("the bytes of the first file in the buffer at the failure").isPositive();
		assertThat(files.committedAtTheFailure).as("the response committed at the failure").isFalse();
		assertThat(result).as("the result").isNotNull();
		assertThat(result.getStatusCode()).as("the status code").isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
		assertThat(result.getBody()).as("the body").isInstanceOfSatisfying(ProblemDetail.class, problem -> {
			assertThat(problem.getStatus()).as("the status of the problem").isEqualTo(500);
			assertThat(problem.getProperties()).as("the fields of the problem")
				.containsEntry("code", "download-failed");
			assertThat(problem.getDetail()).as("the detail of the problem").doesNotContain(marker);
		});
		assertThat(response.getHeader(HttpHeaders.CONTENT_DISPOSITION)).as("the header %s",
				HttpHeaders.CONTENT_DISPOSITION).isNull();
		assertThat(response.getContentAsByteArray()).as("the bytes of the response").isEmpty();
	}

	/** A buffer of 1 byte commits the response with the second byte of the ZIP file, as a container does. */
	@Test
	void downloadThrowsIOExceptionWithAFixedTextAndNoEndRecordWhenAReadFailsAfterTheResponseIsCommitted() {
		response.setBufferSize(1);

		assertThatExceptionOfType(IOException.class).isThrownBy(() -> controller.download(OWNER, twoKeys(), response))
			.withMessage(DOWNLOAD_STOPPED)
			.withNoCause();

		assertThat(files.committedAtTheFailure).as("the response committed at the failure").isTrue();
		byte[] sent = response.getContentAsByteArray();
		assertThat(Bytes.contains(sent, ZIP_LOCAL_HEADER)).as("the local header of the first file in the response")
			.isTrue();
		assertThat(Bytes.contains(sent, ZIP_END_RECORD)).as("an end record of a ZIP file in the response").isFalse();
	}

	private static InputStream twoKeys() {
		return new ByteArrayInputStream("{\"keys\": [\"6f1c2a\", \"7a2d3b\"]}".getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * The files of a ZIP file as the service gives them: the first file with the model of the example file, and then
	 * a read that fails with the exception. It notes the state of the response at the failure.
	 */
	private static final class FailingSecondFile implements Iterable<DownloadFile> {

		private final MockHttpServletResponse response;

		private final RuntimeException failure;

		int bytesAtTheFailure = -1;

		boolean committedAtTheFailure;

		FailingSecondFile(MockHttpServletResponse response, RuntimeException failure) {
			this.response = response;
			this.failure = failure;
		}

		@Override
		public Iterator<DownloadFile> iterator() {
			return new Iterator<>() {

				private int given;

				@Override
				public boolean hasNext() {
					return true;
				}

				@Override
				public DownloadFile next() {
					given++;
					if (given == 1) {
						Invoker example = InvokerModels.of(InvokerFiles.example());
						return new DownloadFile("Example Desk.xml", example);
					}
					if (given == 2) {
						bytesAtTheFailure = response.getContentAsByteArray().length;
						committedAtTheFailure = response.isCommitted();
						throw failure;
					}
					throw new NoSuchElementException();
				}

			};
		}

	}

}
