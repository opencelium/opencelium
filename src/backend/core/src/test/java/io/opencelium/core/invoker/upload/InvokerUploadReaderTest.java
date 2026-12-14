package io.opencelium.core.invoker.upload;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockPart;

import io.opencelium.core.config.ApiPath;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.shared.UploadRefusedException;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.ZipFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The upload reader gives the invoker files of 1 ZIP file of an upload. It reads each entry with the extension
 * {@code .xml}, not case-sensitive, in each folder, in the order of the ZIP file; the file name of an invoker file is
 * the path of its entry, and its content is the bytes of the entry. It skips each folder entry, each entry with another
 * extension, each ZIP file in the ZIP file, each entry in a folder {@code __MACOSX}, and each entry whose name or folder
 * starts with a dot. A part is a ZIP file when its file name ends with {@code .zip}, not case-sensitive.
 * <p>
 * The reader refuses the full upload when it breaks a limit of a ZIP file: the entries unpack to more than 50 MB, also
 * with the skipped entries and also when a header gives a smaller size ({@code upload-too-large}, 413); the ZIP file has
 * no invoker file or more than 100 ({@code invoker-file-count}, 400); the request has XML files and a ZIP file, or 2 ZIP
 * files ({@code upload-file-mix}, 400); the ZIP file is damaged or encrypted, or the part with a ZIP file name is no
 * ZIP file ({@code zip-unreadable}, 400).
 * <p>
 * The tests use the result of the reader only as a sequence that they read once, because the reader can give the
 * entries 1 at a time. A refusal can come at the read or while the sequence is read: each refusal must come before the
 * first invoker file, so that the invoker service keeps nothing of the upload.
 */
class InvokerUploadReaderTest {

	private static final long MB = 1_048_576L;

	/** The largest unpacked size of all entries of a ZIP file. */
	private static final long MAX_UNPACKED = 50 * MB;

	private static final int MAX_FILES = 100;

	private static final MediaType ZIP = MediaType.parseMediaType("application/zip");

	private final UploadReader reader = new UploadReader();

	@Test
	void readGivesEachXmlEntryWithItsPathAndContentInTheOrderOfTheZipFileWhenTheEntriesAreInFolders()
			throws Exception {
		byte[] zip = ZipFiles.zip()
			.entry("jira/jira.xml", desk("Jira"))
			.entry("desk.xml", desk("Desk"))
			.entry("a/b/c/tracker.xml", desk("Tracker"))
			.bytes();

		List<ReadFile> files = filesOf(upload(zipFile("invokers.zip", zip)));

		assertThat(files).extracting(ReadFile::name, ReadFile::text)
			.containsExactly(tuple("jira/jira.xml", desk("Jira")), tuple("desk.xml", desk("Desk")),
					tuple("a/b/c/tracker.xml", desk("Tracker")));
	}

	/** The entries of a ZIP file of macOS Finder: the folder {@code __MACOSX} at the root, with the files {@code ._}. */
	@Test
	void readSkipsEachEntryOfTheFolderMacosxWhenTheZipFileComesFromFinder() throws Exception {
		byte[] zip = ZipFiles.zip()
			.folder("jira/")
			.entry("jira/jira.xml", desk("Jira"))
			.entry("desk.xml", desk("Desk"))
			.folder("__MACOSX/")
			.folder("__MACOSX/jira/")
			.entry("__MACOSX/jira/._jira.xml", desk("Finder Jira"))
			.entry("__MACOSX/._desk.xml", desk("Finder Desk"))
			.entry("__MACOSX/desk.xml", desk("Finder Plain Desk"))
			.bytes();

		List<ReadFile> files = filesOf(upload(zipFile("invokers.zip", zip)));

		assertThat(files).extracting(ReadFile::name).containsExactly("jira/jira.xml", "desk.xml");
	}

	@Test
	void readSkipsAHiddenFileInAFolderAndEachFileInAHiddenFolderWhenTheZipFileHasHiddenEntries() throws Exception {
		byte[] zip = ZipFiles.zip()
			.entry(".desk.xml", desk("Hidden Root"))
			.entry("jira/.jira.xml", desk("Hidden In Folder"))
			.entry(".config/desk.xml", desk("In Hidden Folder"))
			.entry("jira/.cache/jira.xml", desk("In Hidden Subfolder"))
			.entry("jira/jira.xml", desk("Jira"))
			.bytes();

		List<ReadFile> files = filesOf(upload(zipFile("invokers.zip", zip)));

		assertThat(files).extracting(ReadFile::name).containsExactly("jira/jira.xml");
	}

	@Test
	void readSkipsFolderEntriesAndEntriesWithAnotherExtensionWhenTheZipFileHasThem() throws Exception {
		byte[] zip = ZipFiles.zip()
			.folder("jira/")
			.folder("jira.xml/")
			.entry("readme.txt", desk("Text"))
			.entry("jira/jira.xml.bak", desk("Backup"))
			.entry("jira/xml", desk("No Extension"))
			.entry("jira/jira.xml", desk("Jira"))
			.bytes();

		List<ReadFile> files = filesOf(upload(zipFile("invokers.zip", zip)));

		assertThat(files).extracting(ReadFile::name).containsExactly("jira/jira.xml");
	}

	@Test
	void readSkipsAZipFileInTheZipFileWhenItHoldsInvokerFiles() throws Exception {
		byte[] inner = ZipFiles.zip().entry("inner.xml", desk("Inner")).bytes();
		byte[] zip = ZipFiles.zip()
			.entry("more/inner.zip", inner)
			.entry("tracker.xml", desk("Tracker"))
			.bytes();

		List<ReadFile> files = filesOf(upload(zipFile("invokers.zip", zip)));

		assertThat(files).extracting(ReadFile::name).containsExactly("tracker.xml");
	}

	@Test
	void readGivesAnEntryWhenItsExtensionIsXmlInUpperCase() throws Exception {
		byte[] zip = ZipFiles.zip().entry("jira/JIRA.XML", desk("Jira")).bytes();

		List<ReadFile> files = filesOf(upload(zipFile("invokers.zip", zip)));

		assertThat(files).extracting(ReadFile::name, ReadFile::text).containsExactly(tuple("jira/JIRA.XML", desk("Jira")));
	}

	/** The media type of the part is a general one, so only the file name makes the part a ZIP file. */
	@Test
	void readGivesTheEntriesOfTheZipFileWhenItsFileNameEndsWithZipInUpperCase() throws Exception {
		byte[] zip = ZipFiles.zip().entry("jira/jira.xml", desk("Jira")).bytes();

		List<ReadFile> files = filesOf(
				upload(new MockPart("files", "INVOKERS.ZIP", zip, MediaType.APPLICATION_OCTET_STREAM)));

		assertThat(files).extracting(ReadFile::name).containsExactly("jira/jira.xml");
	}

	/**
	 * The entry unpacks to 30 MB, which is far above the largest invoker file that the setting allows, so the reader
	 * gives only its first bytes: 1 byte more than that largest size, which the invoker service refuses by its length.
	 * The invoker file after it is whole.
	 */
	@Test
	void readGivesOnlyTheFirstBytesOfAnEntryAboveTheLargestFileSizeAndTheNextInvokerFileWholeWhenTheEntryIsLarge()
			throws Exception {
		long largestFile = InvokerConfig.MAX_SIZE_MB_UPPER_BOUND * MB;
		byte[] zip = ZipFiles.zip().zeros("big.xml", 30 * MB).entry("desk.xml", desk("Desk")).bytes();

		List<InvokerFile> files = new ArrayList<>();
		reader.read(upload(zipFile("invokers.zip", zip))).forEach(files::add);

		assertThat(files).extracting(InvokerFile::name).containsExactly("big.xml", "desk.xml");
		assertThat(files.get(0).content()).as("the content of the large entry").hasSize((int) largestFile + 1);
		assertThat(new String(files.get(1).content(), StandardCharsets.UTF_8)).as("the content of the next entry")
			.isEqualTo(desk("Desk"));
	}

	/** The skipped entry counts for the unpacked size too. */
	@Test
	void readGivesTheInvokerFilesWhenAllEntriesUnpackToExactly50Mb() throws Exception {
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk("Desk"))
			.zeros("padding.bin", MAX_UNPACKED - bytesOf(desk("Desk")))
			.bytes();

		List<ReadFile> files = filesOf(upload(zipFile("invokers.zip", zip)));

		assertThat(files).extracting(ReadFile::name).containsExactly("desk.xml");
	}

	@Test
	void readRefusesWithUploadTooLargeWhenAllEntriesUnpackTo50MbAndOneByte() {
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk("Desk"))
			.zeros("padding.bin", MAX_UNPACKED - bytesOf(desk("Desk")) + 1)
			.bytes();

		assertRefused(upload(zipFile("invokers.zip", zip)), HttpStatus.CONTENT_TOO_LARGE, "upload-too-large");
	}

	/** Each header of the large entry gives 1 KB, and the entry unpacks to 51 MB. */
	@Test
	void readRefusesWithUploadTooLargeWhenTheHeaderOfAnEntryGivesASmallSizeAndTheEntryUnpacksToMoreThan50Mb() {
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk("Desk"))
			.zeros("big.xml", MAX_UNPACKED + MB)
			.bytes();
		byte[] falseSize = ZipFiles.withFalseSize(zip, "big.xml", 1024);

		assertRefused(upload(zipFile("invokers.zip", falseSize)), HttpStatus.CONTENT_TOO_LARGE, "upload-too-large");
	}

	/** The skipped entries do not count as invoker files. */
	@Test
	void readGivesEachInvokerFileWhenTheZipFileHas100InvokerFilesAndEntriesToSkip() throws Exception {
		ZipFiles.Builder builder = ZipFiles.zip().entry("readme.txt", "100 invoker files");
		for (int number = 1; number <= MAX_FILES; number++) {
			builder.entry("desks/desk-" + number + ".xml", desk("Desk " + number));
		}
		byte[] zip = builder.entry("__MACOSX/desks/._desk-1.xml", desk("Finder")).entry(".desk.xml", desk("Hidden"))
			.bytes();

		List<ReadFile> files = filesOf(upload(zipFile("invokers.zip", zip)));

		assertThat(files).extracting(ReadFile::name).hasSize(MAX_FILES).startsWith("desks/desk-1.xml")
			.endsWith("desks/desk-100.xml");
	}

	@Test
	void readRefusesWithInvokerFileCountWhenTheZipFileHas101InvokerFiles() {
		ZipFiles.Builder builder = ZipFiles.zip();
		for (int number = 1; number <= MAX_FILES + 1; number++) {
			builder.entry("desks/desk-" + number + ".xml", desk("Desk " + number));
		}

		assertRefused(upload(zipFile("invokers.zip", builder.bytes())), HttpStatus.BAD_REQUEST, "invoker-file-count");
	}

	@Test
	void readRefusesWithInvokerFileCountWhenTheZipFileHasNoEntry() {
		byte[] zip = ZipFiles.zip().bytes();

		assertRefused(upload(zipFile("invokers.zip", zip)), HttpStatus.BAD_REQUEST, "invoker-file-count");
	}

	@Test
	void readRefusesWithInvokerFileCountWhenTheZipFileHasOnlyEntriesToSkip() {
		byte[] inner = ZipFiles.zip().entry("inner.xml", desk("Inner")).bytes();
		byte[] zip = ZipFiles.zip()
			.folder("jira/")
			.entry("readme.txt", desk("Text"))
			.entry("__MACOSX/._desk.xml", desk("Finder"))
			.entry("jira/.jira.xml", desk("Hidden"))
			.entry("inner.zip", inner)
			.bytes();

		assertRefused(upload(zipFile("invokers.zip", zip)), HttpStatus.BAD_REQUEST, "invoker-file-count");
	}

	@Test
	void readRefusesWithUploadFileMixWhenTheRequestHasAnXmlFileAndAZipFile() {
		byte[] zip = ZipFiles.zip().entry("jira/jira.xml", desk("Jira")).bytes();

		assertRefused(upload(xmlFile("desk.xml", desk("Desk")), zipFile("invokers.zip", zip)), HttpStatus.BAD_REQUEST,
				"upload-file-mix");
	}

	@Test
	void readRefusesWithUploadFileMixWhenTheRequestHasTwoZipFiles() {
		byte[] first = ZipFiles.zip().entry("jira/jira.xml", desk("Jira")).bytes();
		byte[] second = ZipFiles.zip().entry("desk.xml", desk("Desk")).bytes();

		assertRefused(upload(zipFile("first.zip", first), zipFile("second.zip", second)), HttpStatus.BAD_REQUEST,
				"upload-file-mix");
	}

	/** The ZIP file ends in the compressed data of its second entry, after a whole first entry. */
	@Test
	void readRefusesWithZipUnreadableWhenTheZipFileIsDamaged() {
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk("Desk"))
			.entry("jira/jira.xml", desk("Jira"))
			.bytes();

		assertRefused(upload(zipFile("invokers.zip", ZipFiles.cutInEntry(zip, "jira/jira.xml"))),
				HttpStatus.BAD_REQUEST, "zip-unreadable");
	}

	/**
	 * The ZIP file ends in its central directory, after the data of each entry: all entries are whole, and the end
	 * record is lost, as in a download that stopped too early.
	 */
	@Test
	void readRefusesWithZipUnreadableWhenTheZipFileHasWholeEntriesAndNoEndRecord() {
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk("Desk"))
			.entry("jira/jira.xml", desk("Jira"))
			.bytes();

		assertRefused(upload(zipFile("invokers.zip", Arrays.copyOf(zip, zip.length - 30))), HttpStatus.BAD_REQUEST,
				"zip-unreadable");
	}

	/**
	 * The second entry has a name with an umlaut in the code page ISO 8859-1, as an old Windows tool writes it, and
	 * without the flag for UTF-8 names. The reader decodes names as UTF-8, so it cannot read the name.
	 */
	@Test
	void readRefusesWithZipUnreadableWhenTheNameOfAnEntryIsNotUtf8() throws Exception {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream out = new ZipOutputStream(bytes, StandardCharsets.ISO_8859_1)) {
			for (String name : List.of("desk.xml", "jira/\u00e4.xml")) {
				out.putNextEntry(new ZipEntry(name));
				out.write(desk("Desk").getBytes(StandardCharsets.UTF_8));
				out.closeEntry();
			}
		}

		assertRefused(upload(zipFile("invokers.zip", bytes.toByteArray())), HttpStatus.BAD_REQUEST, "zip-unreadable");
	}

	/**
	 * The part has a ZIP file name, and its content is a valid invoker file and not a ZIP file. A real ZIP file
	 * without an invoker file gives {@code invoker-file-count} instead.
	 */
	@Test
	void readRefusesWithZipUnreadableWhenThePartWithAZipFileNameIsNotAZipFile() {
		byte[] notAZip = desk("Desk").getBytes(StandardCharsets.UTF_8);

		assertRefused(upload(zipFile("invokers.zip", notAZip)), HttpStatus.BAD_REQUEST, "zip-unreadable");
	}

	/** The first entry is plain, and the second entry is encrypted. */
	@Test
	void readRefusesWithZipUnreadableWhenAnEntryOfTheZipFileIsEncrypted() {
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk("Desk"))
			.entry("jira/jira.xml", desk("Jira"))
			.bytes();

		assertRefused(upload(zipFile("invokers.zip", ZipFiles.withEncryptedEntry(zip, "jira/jira.xml"))),
				HttpStatus.BAD_REQUEST, "zip-unreadable");
	}

	/** Reads the invoker files of the request once, in their order, as their names and their texts in UTF-8. */
	private List<ReadFile> filesOf(MockHttpServletRequest request) throws IOException, ServletException {
		List<ReadFile> files = new ArrayList<>();
		for (InvokerFile file : reader.read(request)) {
			files.add(new ReadFile(file.name(), new String(file.content(), StandardCharsets.UTF_8)));
		}
		return files;
	}

	/**
	 * The reader refuses the request before it gives the first invoker file, with the error that has the status code
	 * and the error code.
	 */
	private void assertRefused(MockHttpServletRequest request, HttpStatus status, String code) {
		assertThatExceptionOfType(UploadRefusedException.class).isThrownBy(() -> {
			Iterable<InvokerFile> files = reader.read(request);
			assertThat(files.iterator().hasNext()).as("a first invoker file of the refused upload").isFalse();
		}).satisfies(refused -> {
			ResponseEntity<ProblemDetail> response = refused.error().response();
			assertThat(response.getStatusCode()).as("the status code of the refusal").isEqualTo(status);
			assertThat(response.getBody()).as("the problem detail of the refusal").isNotNull();
			assertThat(response.getBody().getProperties()).as("the fields of the problem detail")
				.containsEntry("code", code);
		});
	}

	/** A multipart request of an upload with the parts in their order. */
	private static MockHttpServletRequest upload(MockPart... parts) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ApiPath.PREFIX + "/invokers");
		request.setContentType(MediaType.MULTIPART_FORM_DATA_VALUE + "; boundary=oc");
		for (MockPart part : parts) {
			request.addPart(part);
		}
		return request;
	}

	private static MockPart zipFile(String fileName, byte[] zip) {
		return new MockPart("files", fileName, zip, ZIP);
	}

	private static MockPart xmlFile(String fileName, String text) {
		return new MockPart("files", fileName, text.getBytes(StandardCharsets.UTF_8), MediaType.APPLICATION_XML);
	}

	/** The example file with the invoker name {@code Example Desk <suffix>}, so that each entry has its own text. */
	private static String desk(String suffix) {
		return InvokerFiles.example().replace("<name>Example Desk</name>", "<name>Example Desk " + suffix + "</name>");
	}

	private static long bytesOf(String text) {
		return text.getBytes(StandardCharsets.UTF_8).length;
	}

	/**
	 * @param name the file name of an invoker file
	 * @param text its content in UTF-8
	 */
	private record ReadFile(String name, String text) {

	}

}
