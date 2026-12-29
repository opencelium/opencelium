package io.opencelium.core.invoker.store;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.MemberOnly;
import io.opencelium.core.authz.TenantAdminOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.MultipartConfig;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.model.ErrorField;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.WarningField;
import io.opencelium.core.invoker.shared.InvokerApiDocs;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.shared.UploadRefusedException;
import io.opencelium.core.invoker.upload.UploadReader;
import io.opencelium.core.invoker.xml.InvokerXmlWriter;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@Tag(name = "Invokers", description = "The invokers that an OpenCelium user owns or that are shared with the user: the"
		+ " upload of invoker files, the make of an invoker from its JSON form, the list, the read and the download.")
class InvokerController {

	static final String PATH = ApiPath.PREFIX + "/invokers";

	static final String KEY_PATH = PATH + "/{key}";

	static final String DOWNLOAD_PATH = PATH + "/download";

	private static final String ZIP_FILE_NAME = "invokers.zip";

	private static final MediaType ZIP = new MediaType("application", "zip");

	/**
	 * Spring writes the text form of a body to the log, at the level TRACE without a cut, and an array shows its bytes:
	 * the body is a stream with this text. A {@code ByteArrayResource} is no solution: Spring answers the header
	 * {@code Range} with a part of it.
	 */
	private static final String FILE_DESCRIPTION = "invoker file";

	private static final String DOWNLOAD_STOPPED = "The download of the invoker files stopped.";

	private static final String REPLACE_PARAMETER = "replace";

	private static final String REPLACE_VALUE = "true";

	private static final String ALL_INVOKERS = "all=true";

	/** Only the class of an exception goes to the log: its text can hold a value of a file. */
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

	@MemberOnly
	@InUserLine
	@PostMapping(PATH)
	@Operation(summary = "Upload invoker files or make an invoker",
			description = "An upload is a multipart request with 1 to " + InvokerConfig.MAX_UPLOAD_FILES + " XML"
					+ " files, or with 1 ZIP file of invoker files. Core checks each file and keeps the invoker of each"
					+ " valid file, with the OpenCelium user as its owner. An old invoker file is converted first. The"
					+ " response has 1 item for each file, in the order of the request or of the entries of the ZIP"
					+ " file. A file with errors is no error response: its item gives the errors. An upload that breaks"
					+ " a limit keeps no invoker. A make is a request with the media type application/json and the JSON"
					+ " form of 1 invoker. Core checks it and keeps the invoker with the OpenCelium user as its owner"
					+ " and no ACL entries. The response is the JSON form of the new invoker with its key. A sender"
					+ " that was deleted after its login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "For an upload: the invoker files, at most " + MultipartConfig.MAX_REQUEST_MB
							+ " MB in all. For a make: the JSON form of the invoker. Core does not use the fields key,"
							+ " owner and icon, and the field body of each request and response.",
					content = { @Content(mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
							schema = @Schema(implementation = UploadForm.class)),
							@Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
									schema = @Schema(implementation = InvokerApiDocs.InvokerForm.class)) }))
	@Parameter(name = REPLACE_PARAMETER, in = ParameterIn.QUERY, schema = @Schema(type = "string",
			allowableValues = REPLACE_VALUE), description = "Only for an upload. With the value true, a file replaces"
					+ " the invoker of the owner with the same invoker name. Without it, core keeps such a file as a new"
					+ " invoker: the invoker name gets _ and the lowest available number, for example GitHub_2, and the"
					+ " item of the file has the warning name-in-use.")
	@ApiResponse(responseCode = "200", description = "The upload result: 1 item for each invoker file.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					array = @ArraySchema(schema = @Schema(implementation = UploadItem.class))))
	@ApiResponse(responseCode = "201", description = "The make result: the JSON form of the new invoker with the field"
			+ " key. The header Location is the path of the new invoker, and the header ETag is its revision number"
			+ " \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = InvokerApiDocs.InvokerForm.class)))
	@ApiResponse(responseCode = "400", description = "invoker-file-count: the upload or its ZIP file has no invoker"
			+ " file, or more than " + InvokerConfig.MAX_UPLOAD_FILES + ". upload-file-mix: a part is not a file, or"
			+ " the upload has an XML file and a ZIP file, or 2 ZIP files. zip-unreadable: the ZIP file is damaged or"
			+ " encrypted, or it is not a ZIP file. invalid-change-body: the body of a make is not 1 JSON object."
			+ " invalid-invoker: the invoker of a make breaks the invoker format. The field errors names each error"
			+ " with the JSONPath of its part in the JSON form of the invoker.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, InvokerApiDocs.CheckErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the upload has replace=true, somebody locked"
			+ " the OpenCelium user during the upload, and a later file replaces an invoker. The invokers of the files"
			+ " before that file are kept.")
	@ApiResponse(responseCode = "409", description = "invoker-name-conflict: with replace=true, other requests"
			+ " changed the invoker that a file replaces at the same time, and the upload stopped at 1 file. The"
			+ " invokers of the files before it are kept."
			+ " invoker-name-in-use: another invoker of the OpenCelium user has the invoker name of a make. The"
			+ " comparison is not case-sensitive.")
	@ApiResponse(responseCode = "413", description = "upload-too-large: the upload is larger than "
			+ MultipartConfig.MAX_REQUEST_MB + " MB, or the entries of the ZIP file are larger than "
			+ InvokerConfig.MAX_ZIP_UNPACKED_MB + " MB when unpacked. invoker-too-large: the body of a make is larger"
			+ " than the setting " + InvokerConfig.MAX_SIZE_MB + ".")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the request is not a multipart request"
			+ " and not JSON.")
	@ApiResponse(responseCode = "500", description = "upload-failed: the upload ended with an unexpected error. The"
			+ " invokers of the files before the error are kept. make-failed: the make ended with an unexpected error."
			+ " Read the list of the invokers to see whether core kept the invoker.")
	@ApiResponse(responseCode = "503", description = InvokerError.BUSY_TEXT)
	ResponseEntity<?> upload(@AuthenticationPrincipal UserPrincipal principal, HttpServletRequest request) {
		try {
			List<UploadResult> results = invokers.upload(principal, reader.read(request), permitsReplace(request));
			return ResponseEntity.ok(results.stream().map(UploadItem::of).toList());
		}
		catch (UploadRefusedException refused) {
			return refused.error().response();
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (IOException | ServletException | RuntimeException failure) {
			log.error("The upload of invoker files failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return InvokerError.UPLOAD_FAILED.response();
		}
	}

	/**
	 * Hidden, because the OpenAPI document has 1 operation for a method and a path: {@link #upload} describes the make
	 * too.
	 */
	@MemberOnly
	@InUserLine
	@PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
	@Hidden
	ResponseEntity<?> make(@AuthenticationPrincipal UserPrincipal principal, InputStream body) {
		try {
			return switch (invokers.make(principal, body)) {
				case MakeResult.Made made -> ResponseEntity.created(locationOf(made.key()))
					.eTag(strongEntityTag(made.revision()))
					.body(MadeResponse.of(made));
				case MakeResult.Invalid invalid -> InvokerError.INVALID_INVOKER
					.responseWithErrors(invalid.errors().stream().map(InvokerJsonForm::errorField).toList());
				case MakeResult.Refused refused -> refused.error().response();
			};
		}
		catch (IOException | RuntimeException failure) {
			log.error("The make of an invoker failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return InvokerError.MAKE_FAILED.response();
		}
	}

	private static URI locationOf(String key) {
		return UriComponentsBuilder.fromPath(KEY_PATH).buildAndExpand(key).toUri();
	}

	/**
	 * Reads the query string: before the upload reader, {@code getParameter} would make the servlet container read the
	 * parts, and the reader could then not answer a limit of the container with its own error.
	 */
	private static boolean permitsReplace(HttpServletRequest request) {
		List<String> values = UriComponentsBuilder.newInstance()
			.query(request.getQueryString())
			.build()
			.getQueryParams()
			.get(REPLACE_PARAMETER);
		return List.of(REPLACE_VALUE).equals(values);
	}

	@InUserLine
	@GetMapping(PATH)
	@Operation(summary = "List the invokers",
			description = "A JSON array without pages, in the order of the invoker names: 1 item for each invoker that"
					+ " the OpenCelium user owns, and for each invoker with an ACL entry for the user or for each"
					+ " OpenCelium user. The query parameter all=true gives the list of each invoker of the tenant."
					+ " The list shortens long descriptions and tags; the read of 1 invoker gives the full texts.")
	@Parameter(name = "all", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = "true"),
			description = "With the value true: the list of each invoker of the tenant, in the same form. Only for the"
					+ " permission rule tenant admin, and another OpenCelium user gets 403 with the error"
					+ " access-denied. The field access of each item is then the access level of the tenant admin.")
	@ApiResponse(responseCode = "200", description = "The invokers.")
	@ApiResponse(responseCode = "403", description = "access-denied: the query parameter all=true, and the OpenCelium"
			+ " user does not pass the permission rule tenant admin.")
	@ApiResponse(responseCode = "503", description = InvokerError.BUSY_TEXT)
	List<ListItem> list(@AuthenticationPrincipal UserPrincipal principal) {
		return invokers.list(principal).stream().map(ListItem::of).toList();
	}

	@TenantAdminOnly
	@InUserLine
	@GetMapping(path = PATH, params = ALL_INVOKERS)
	@Hidden
	List<ListItem> listAll(@AuthenticationPrincipal UserPrincipal principal) {
		return invokers.listAll(principal).stream().map(ListItem::of).toList();
	}

	@InUserLine
	@GetMapping(KEY_PATH)
	@Operation(summary = "Read an invoker",
			description = "Gives the JSON form of the invoker and the field icon, to an OpenCelium user with the access"
					+ " level view or higher. The header ETag is the revision number of the invoker, for example"
					+ " \"8\". A change sends it back in the header If-Match.")
	@ApiResponse(responseCode = "200", description = "The JSON form of the invoker, with the field icon: the"
			+ " fingerprint of the icon of the invoker, or null without an icon.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = InvokerApiDocs.InvokerForm.class)))
	@ApiResponse(responseCode = "404", description = "invoker-not-found: no invoker has the key, or the OpenCelium user"
			+ " has no access level on it.")
	@ApiResponse(responseCode = "503", description = InvokerError.BUSY_TEXT)
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The invoker key.") @PathVariable String key) {
		return invokers.readWithIcon(principal, key)
			.<ResponseEntity<?>>map(found -> ResponseEntity.ok()
				.eTag(strongEntityTag(found.revision()))
				.body(ReadResponse.of(found)))
			.orElseGet(InvokerError.INVOKER_NOT_FOUND::response);
	}

	private static String strongEntityTag(long revision) {
		return "\"" + revision + "\"";
	}

	@InUserLine
	@PostMapping(DOWNLOAD_PATH)
	@Operation(summary = "Download invoker files",
			description = "Gives the XML file of 1 invoker, or the ZIP file " + ZIP_FILE_NAME + " with the XML file of"
					+ " each of 2 or more invokers, as an attachment. The body names the invokers by their keys, or"
					+ " names each invoker of the list with {\"all\": true}. Core reads the body whatever its media"
					+ " type is.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The invokers of the download.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = DownloadForm.class))))
	@ApiResponse(responseCode = "200", description = "The XML file of 1 invoker, or the ZIP file of 2 or more"
			+ " invokers, with the header Content-Disposition.",
			content = { @Content(mediaType = MediaType.APPLICATION_XML_VALUE,
					schema = @Schema(type = "string", format = "binary", description = "The invoker file.")),
					@Content(mediaType = "application/zip", schema = @Schema(type = "string", format = "binary",
							description = "The ZIP file of the invoker files.")) })
	@ApiResponse(responseCode = "400", description = "invalid-download-request: the body is neither {\"keys\":"
			+ " [...]} with 1 to " + InvokerConfig.MAX_DOWNLOAD_KEYS + " invoker keys nor {\"all\": true}.")
	@ApiResponse(responseCode = "404", description = "invoker-not-found: no invoker has a key, or the OpenCelium user"
			+ " has no access level on it. The field keys names these keys, and no file comes. no-invokers: the body is"
			+ " {\"all\": true}, and the list of the OpenCelium user is empty.")
	@ApiResponse(responseCode = "500", description = "download-failed: the download ended with an unexpected error"
			+ " before the first byte of the response. After the first byte, the connection closes without an error"
			+ " response.")
	@ApiResponse(responseCode = "503", description = InvokerError.BUSY_TEXT)
	ResponseEntity<?> download(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true) InputStream body, HttpServletResponse response) throws IOException {
		Optional<DownloadRequest> request = DownloadRequest.read(body);
		if (request.isEmpty()) {
			return InvokerError.INVALID_DOWNLOAD_REQUEST.response();
		}
		try {
			return switch (invokers.download(principal, request.get())) {
				case InvokerDownload.Single single -> xmlFile(single.file());
				case InvokerDownload.Many many -> {
					writeZip(many.files(), response);
					yield null;
				}
				case InvokerDownload.NotFound notFound -> InvokerError.INVOKER_NOT_FOUND.response(notFound.keys());
				case InvokerDownload.NoInvokers none -> InvokerError.NO_INVOKERS.response();
			};
		}
		catch (RuntimeException failure) {
			return downloadFailed(failure, response);
		}
	}

	private static ResponseEntity<InputStreamResource> xmlFile(DownloadFile file) throws IOException {
		ByteArrayOutputStream content = new ByteArrayOutputStream();
		InvokerXmlWriter.write(file.invoker(), content);
		ContentDisposition disposition = ContentDisposition.attachment()
			.filename(file.fileName(), StandardCharsets.UTF_8)
			.build();
		return ResponseEntity.ok()
			.header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
			.contentType(MediaType.APPLICATION_XML)
			.contentLength(content.size())
			.body(new InputStreamResource(new ByteArrayInputStream(content.toByteArray()), FILE_DESCRIPTION));
	}

	/**
	 * In the request thread: each file comes from the database during the write, and a thread that core starts in
	 * another way has no current tenant.
	 */
	private static void writeZip(Iterable<DownloadFile> files, HttpServletResponse response) throws IOException {
		response.setContentType(ZIP.toString());
		response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
				ContentDisposition.attachment().filename(ZIP_FILE_NAME).build().toString());
		AbortableZipStream zip = new AbortableZipStream(new UnflushedStream(response.getOutputStream()));
		boolean complete = false;
		try {
			for (DownloadFile file : files) {
				zip.putNextEntry(new ZipEntry(file.fileName()));
				InvokerXmlWriter.write(file.invoker(), zip);
				zip.closeEntry();
			}
			zip.close();
			complete = true;
		}
		finally {
			if (!complete) {
				zip.abort();
			}
		}
	}

	private ResponseEntity<?> downloadFailed(RuntimeException failure, HttpServletResponse response)
			throws IOException {
		log.error("The download of invoker files failed with an exception of the class " + failure.getClass().getName()
				+ ".");
		if (response.isCommitted()) {
			// The container then closes the connection, so that no client gets a ZIP file that looks complete.
			throw new IOException(DOWNLOAD_STOPPED);
		}
		response.reset();
		return InvokerError.DOWNLOAD_FAILED.response();
	}

	/**
	 * The writer of an XML file flushes its stream at the end, and a flush commits the response: a later read that
	 * fails could then give no error response.
	 */
	private static final class UnflushedStream extends FilterOutputStream {

		UnflushedStream(OutputStream out) {
			super(out);
		}

		@Override
		public void write(byte[] bytes, int offset, int length) throws IOException {
			// FilterOutputStream would write each byte alone.
			out.write(bytes, offset, length);
		}

		@Override
		public void flush() {
		}

	}

	private static final class AbortableZipStream extends ZipOutputStream {

		AbortableZipStream(OutputStream out) {
			super(out, StandardCharsets.UTF_8);
		}

		/**
		 * Not {@code close}: it writes the list of the entries, and the ZIP file would look complete. The deflater
		 * holds native memory, so it must end here.
		 */
		void abort() {
			def.end();
		}

	}

	@Schema(name = "InvokerUploadItem", description = "The result of 1 invoker file of an upload.")
	record UploadItem(@Schema(description = "The file name, or the path of the entry in the ZIP file.") String file,
			@Schema(description = "Only for a kept invoker: the invoker key of the new or the replaced invoker.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String key,
			@Schema(description = "Only for a kept invoker: the invoker name of the new or the replaced invoker.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String name,
			@Schema(description = "The result of the file.", allowableValues = { CREATED, REPLACED, INVALID })
			String result,
			@Schema(description = "Only for an old invoker file: true, because core converted it.")
			@JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean converted,
			@Schema(description = "Only for a file that core changed: the conversion warnings, then the warning about"
					+ " the invoker name.") @JsonInclude(JsonInclude.Include.NON_EMPTY) List<WarningField> warnings,
			@Schema(description = "Only for an invalid file: the errors of the file.")
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<ErrorField> errors) {

		static UploadItem of(UploadResult result) {
			return switch (result) {
				case UploadResult.Created created -> new UploadItem(created.file(), created.key(), created.name(),
						CREATED, created.converted(), warningFields(created.warnings()), List.of());
				case UploadResult.Replaced replaced -> new UploadItem(replaced.file(), replaced.key(), replaced.name(),
						REPLACED, replaced.converted(), warningFields(replaced.warnings()), List.of());
				case UploadResult.Invalid invalid -> new UploadItem(invalid.file(), null, null, INVALID,
						invalid.converted(), warningFields(invalid.warnings()),
						invalid.errors().stream().map(ErrorField::of).toList());
			};
		}

		private static List<WarningField> warningFields(List<InvokerWarning> warnings) {
			return warnings.stream().map(WarningField::of).toList();
		}

		@Override
		public String toString() {
			// Without the names, which can hold a value of the file: Spring writes the body of a response to the log.
			return "UploadItem[result=" + result + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "InvokerListItem", description = "An invoker of the list. Each field is in the item, also a field"
			+ " with null.")
	record ListItem(@Schema(description = "The invoker key.") String key,
			@Schema(description = "The invoker name.") String name,
			@Schema(description = "The description of the invoker, or null. Of a longer one: the first "
					+ InvokerSummary.MAX_DESCRIPTION_LENGTH + " characters and then an ellipsis.") String description,
			@Schema(description = "The first " + InvokerSummary.MAX_TAGS + " tags of the invoker, with the first "
					+ InvokerSummary.MAX_TAG_LENGTH + " characters of each, or an empty array.") List<String> tags,
			@Schema(description = "The number of operations of the invoker.") int operations,
			@Schema(description = "The username of the owner.") String owner,
			@Schema(description = "The access level of the OpenCelium user who lists: view, edit, delete or admin.")
			String access,
			@Schema(description = "The fingerprint of the icon of the invoker, or null without an icon.")
			String icon) {

		static ListItem of(InvokerListItem item) {
			return new ListItem(item.key(), item.name(), item.description(), item.tags(), item.operations(),
					item.owner(), item.access(), item.icon());
		}

		@Override
		public String toString() {
			// Without the texts of the invoker and the username: Spring writes the body of a response to the log.
			return "ListItem[key=" + key + ", operations=" + operations + ", access=" + access + "]";
		}

	}

	/** No bare map: Spring writes the text form of a body to the log, and the JSON form can hold a credential. */
	record ReadResponse(@JsonValue Map<String, Object> invoker) {

		private static final String ICON = "icon";

		static ReadResponse of(InvokerWithIcon found) {
			Map<String, Object> fields = new LinkedHashMap<>(InvokerJsonForm.of(found.invoker()));
			fields.put(ICON, found.icon());
			return new ReadResponse(fields);
		}

		@Override
		public String toString() {
			return "ReadResponse[invoker=present]";
		}

	}

	/** No bare map, as {@link ReadResponse}. */
	record MadeResponse(@JsonValue Map<String, Object> invoker) {

		private static final String KEY = "key";

		static MadeResponse of(MakeResult.Made made) {
			Map<String, Object> fields = new LinkedHashMap<>();
			fields.put(KEY, made.key());
			fields.putAll(InvokerJsonForm.of(made.invoker()));
			return new MadeResponse(fields);
		}

		@Override
		public String toString() {
			return "MadeResponse[invoker=present]";
		}

	}

	@Schema(name = "InvokerUpload", description = "The parts of an upload: each part is 1 invoker file.")
	record UploadForm(@ArraySchema(schema = @Schema(type = "string", format = "binary"),
			arraySchema = @Schema(description = "XML invoker files, or 1 ZIP file of invoker files. The name of a"
					+ " part is free.")) List<String> files) {

	}

	@Schema(name = "InvokerDownload", description = "The invokers of a download: only the field keys, or only the"
			+ " field all with the value true.")
	record DownloadForm(@ArraySchema(minItems = 1, maxItems = InvokerConfig.MAX_DOWNLOAD_KEYS,
			arraySchema = @Schema(description = "The invoker keys. A key can stand 2 times.")) List<String> keys,
			@Schema(description = "True for each invoker of the list.", allowableValues = "true") Boolean all) {

	}

}
