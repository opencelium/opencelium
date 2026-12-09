package io.opencelium.core.invoker.store;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.invoker.ErrorField;
import io.opencelium.core.invoker.InvokerError;
import io.opencelium.core.invoker.UploadRefusedException;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.upload.UploadReader;
import io.opencelium.core.invoker.xml.InvokerXmlWriter;

/**
 * The endpoints of the invokers of an OpenCelium user. Each endpoint makes 1 call of {@link InvokerService}, which holds
 * the rules, and changes the result into a response. A session JWT is sufficient.
 * <p>
 * The upload takes a multipart request with XML files or with 1 ZIP file of invoker files. Its response has 1 item for
 * each invoker file, in the order of the request or of the entries of the ZIP file, and the file name of an item of a
 * ZIP file is the path of its entry. An upload that breaks a limit gets its error response and keeps no invoker. The
 * query parameter {@value #REPLACE_PARAMETER} with the only value {@value #REPLACE_VALUE} permits a file to replace
 * the invoker of the owner with its invoker name; any other value, and no parameter, permit no replace. The read gives
 * the JSON form of 1 invoker to its owner. The download takes the body {@code {"keys": ["<invoker key>"]}} and gives the
 * owner the XML file of the invoker. A body of another form gets the error {@code invalid-download-request}.
 */
@RestController
class InvokerController {

	static final String PATH = ApiPath.PREFIX + "/invokers";

	static final String KEY_PATH = PATH + "/{key}";

	static final String DOWNLOAD_PATH = PATH + "/download";

	private static final String FILE_EXTENSION = ".xml";

	/**
	 * The text form of the body of the download. Spring writes the text form of a response body to the log, at the level
	 * TRACE without a cut, so the body is not a bare array of bytes: the text form of an array is its bytes as numbers,
	 * and the file can hold credentials. The text form of an {@link InputStreamResource} is its description. It is no
	 * {@code ByteArrayResource}, because Spring adds the header {@code Accept-Ranges} to a response with that type and
	 * answers a request with the header {@code Range} with a part of the file. Spring cannot find the length of an
	 * {@code InputStreamResource}, so the response gives the length of the file itself.
	 */
	private static final String FILE_DESCRIPTION = "invoker file";

	private static final String REPLACE_PARAMETER = "replace";

	private static final String REPLACE_VALUE = "true";

	private static final Log log = LogFactory.getLog(InvokerController.class);

	private static final String CREATED = "created";

	private static final String REPLACED = "replaced";

	private static final String INVALID = "invalid";

	private final UploadReader reader;

	private final InvokerService invokers;

	InvokerController(UploadReader reader, InvokerService invokers) {
		this.reader = reader;
		this.invokers = invokers;
	}

	/**
	 * A refused upload gets the error response of its limit. An unexpected error of the upload gets the error response
	 * {@code upload-failed}. The log line and the response name no value of a file, because the text of an exception
	 * can hold one: the log line holds only the class of the exception. The invokers of the files before the error stay.
	 */
	@PostMapping(PATH)
	ResponseEntity<?> upload(@AuthenticationPrincipal UserPrincipal principal, HttpServletRequest request) {
		try {
			List<UploadResult> results = invokers.upload(principal, reader.read(request), permitsReplace(request));
			return ResponseEntity.ok(results.stream().map(UploadItem::of).toList());
		}
		catch (UploadRefusedException refused) {
			return refused.error().response();
		}
		catch (IOException | ServletException | RuntimeException failure) {
			log.error("The upload of invoker files failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return InvokerError.UPLOAD_FAILED.response();
		}
	}

	/**
	 * Reads the query string, not the parameters of the request: a read of a parameter of a multipart request makes the
	 * servlet container read the parts at once, before the upload reader reads them, and the reader could then no longer
	 * answer a limit of the container with its own error response.
	 */
	private static boolean permitsReplace(HttpServletRequest request) {
		List<String> values = UriComponentsBuilder.newInstance()
			.query(request.getQueryString())
			.build()
			.getQueryParams()
			.get(REPLACE_PARAMETER);
		return List.of(REPLACE_VALUE).equals(values);
	}

	/** An unknown key and the key of the invoker of another owner give the same response. */
	@GetMapping(KEY_PATH)
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String key) {
		return invokers.read(principal, key)
			.<ResponseEntity<?>>map(invoker -> ResponseEntity.ok(new ReadResponse(InvokerJsonForm.of(invoker))))
			.orElseGet(InvokerError.INVOKER_NOT_FOUND::response);
	}

	/**
	 * The XML file of an invoker, with the invoker name and the extension {@value #FILE_EXTENSION} as its file name. The
	 * media type of the body is not examined: a body that is not a download request gets the error response, whatever
	 * its media type is. An unknown key and the key of the invoker of another owner give the same response, with the key
	 * of the request in the field {@code keys}. The file is complete in memory before the first byte of the response, so
	 * a failure of the writer gives no part of a file.
	 */
	@PostMapping(DOWNLOAD_PATH)
	ResponseEntity<?> download(@AuthenticationPrincipal UserPrincipal principal, InputStream body) throws IOException {
		Optional<DownloadRequest> request = DownloadRequest.read(body);
		if (request.isEmpty()) {
			return InvokerError.INVALID_DOWNLOAD_REQUEST.response();
		}
		String key = request.get().key();
		Optional<Invoker> invoker = invokers.read(principal, key);
		if (invoker.isEmpty()) {
			return InvokerError.INVOKER_NOT_FOUND.response(List.of(key));
		}
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		InvokerXmlWriter.write(invoker.get(), file);
		ContentDisposition disposition = ContentDisposition.attachment()
			.filename(invoker.get().name() + FILE_EXTENSION, StandardCharsets.UTF_8)
			.build();
		return ResponseEntity.ok()
			.header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
			.contentType(MediaType.APPLICATION_XML)
			.contentLength(file.size())
			.body(new InputStreamResource(new ByteArrayInputStream(file.toByteArray()), FILE_DESCRIPTION));
	}

	/**
	 * The item of an upload result in the JSON form: {@code key} and {@code name} are only in the item of a kept
	 * invoker, {@code warnings} is only in the item of a file that core changed, and {@code errors} is only in the
	 * item of a file with errors.
	 *
	 * @param file     the name of the invoker file
	 * @param key      the invoker key of the new or the replaced invoker
	 * @param name     the invoker name of the new or the replaced invoker
	 * @param result   {@code created}, {@code replaced} or {@code invalid}
	 * @param warnings what core changed in the file
	 * @param errors   the errors of the file in the form of the check result
	 */
	record UploadItem(String file, @JsonInclude(JsonInclude.Include.NON_NULL) String key,
			@JsonInclude(JsonInclude.Include.NON_NULL) String name, String result,
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<WarningField> warnings,
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<ErrorField> errors) {

		static UploadItem of(UploadResult result) {
			return switch (result) {
				case UploadResult.Created created -> new UploadItem(created.file(), created.key(), created.name(),
						CREATED, created.warnings().stream().map(WarningField::of).toList(), List.of());
				case UploadResult.Replaced replaced ->
					new UploadItem(replaced.file(), replaced.key(), replaced.name(), REPLACED, List.of(), List.of());
				case UploadResult.Invalid invalid -> new UploadItem(invalid.file(), null, null, INVALID, List.of(),
						invalid.errors().stream().map(ErrorField::of).toList());
			};
		}

		/**
		 * Without the file name and the invoker name: Spring writes the body of a response to the log, and a name can
		 * hold a value of the file.
		 */
		@Override
		public String toString() {
			return "UploadItem[result=" + result + "]";
		}

	}

	/**
	 * A warning of an upload item in the JSON form, with its fixed code and its fixed message.
	 *
	 * @param code    the code that the HTTP client compares
	 * @param message the fixed text for a person
	 */
	record WarningField(String code, String message) {

		static WarningField of(UploadWarning warning) {
			return new WarningField(warning.code(), warning.message());
		}

	}

	/**
	 * The JSON form of an invoker as the body of a response: the fields of the map are the JSON object. It is no bare
	 * map, because Spring writes the text form of a body to the log, and the JSON form holds the values of the file,
	 * which can be credentials.
	 *
	 * @param invoker the fields of the JSON object of the invoker
	 */
	record ReadResponse(@JsonValue Map<String, Object> invoker) {

		@Override
		public String toString() {
			return "ReadResponse[invoker=present]";
		}

	}

}
