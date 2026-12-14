package io.opencelium.core.invoker.check;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.model.CheckErrorCode.DOCTYPE_NOT_ALLOWED;
import static io.opencelium.core.invoker.model.CheckErrorCode.SYNTAX_ERROR;
import static io.opencelium.core.invoker.model.CheckErrorCode.TOO_DEEP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The XML reader of the check. A document type definition is 1 error, and the reader reads no entity, no file and
 * no address of the network that the document type definition names. An element deeper than 64 levels is 1 error; the
 * root element is at the level 1. A file that is not well-formed XML gives 1 error, with the line of the error and the
 * element path of the innermost element that is open at the error. An error where no element is open, before the root
 * element opens or after it closed, has its line and no element path. No error keeps a text of the XML parser, because
 * such a text can name a part of the file.
 */
class InvokerFileParserTest {

	/** A parse that opens a connection waits for an answer that never comes; the test ends it after this time. */
	private static final Duration PARSE_TIME_LIMIT = Duration.ofSeconds(10);

	private final InvokerFileParser parser = new InvokerFileParser();

	@Test
	void parseGivesNoErrorWhenTheFileIsSafeAndWellFormed() {
		assertThat(parse(InvokerFiles.example())).isEmpty();
	}

	@Test
	void parseGivesOneDoctypeErrorOnItsLineWithoutAPathOrTheEntityTextWhenTheDoctypeHasAnInternalEntity() {
		String text = InvokerFiles.marker();

		List<CheckError> errors = parse(InvokerFiles.withInternalEntity(text));

		assertThat(errors).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo(DOCTYPE_NOT_ALLOWED);
			assertThat(error.line()).isEqualTo(2);
			assertThat(error.path()).as("the element path before the root element opens").isNull();
		});
		assertThat(errors.toString()).as("the errors").doesNotContain(text);
	}

	@Test
	void parseGivesOneDoctypeErrorWithoutTheContentOfTheFileWhenAnExternalEntityNamesAFileOfTheHost(@TempDir Path dir)
			throws IOException {
		String content = InvokerFiles.marker();
		Path markerFile = Files.writeString(dir.resolve("marker.txt"), content);
		String file = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
				+ "<!DOCTYPE invoker [<!ENTITY desk SYSTEM \"" + markerFile.toUri() + "\">]>\n"
				+ "<invoker formatVersion=\"1\">\n"
				+ "  <name>&desk;</name>\n"
				+ "</invoker>\n";

		List<CheckError> errors = parse(file);

		assertThat(errors).singleElement().extracting(CheckError::code).isEqualTo(DOCTYPE_NOT_ALLOWED);
		assertThat(errors.toString()).as("the errors").doesNotContain(content);
	}

	/**
	 * The local port accepts no connection itself: a connection that the parse opened waits in the queue of the port,
	 * so a port with an empty queue after the parse got no connection.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("documentTypeDefinitionsWithALocalAddress")
	void parseGivesOneDoctypeErrorAndOpensNoConnectionWhenTheDocumentTypeDefinitionNamesALocalPort(String form,
			String fileOfPort) throws IOException {
		try (ServerSocketChannel port = ServerSocketChannel.open()) {
			port.bind(new InetSocketAddress("127.0.0.1", 0));
			port.configureBlocking(false);
			String file = fileOfPort.formatted(((InetSocketAddress) port.getLocalAddress()).getPort());

			List<CheckError> errors = assertTimeoutPreemptively(PARSE_TIME_LIMIT, () -> parse(file));

			assertThat(errors).singleElement().extracting(CheckError::code).isEqualTo(DOCTYPE_NOT_ALLOWED);
			try (SocketChannel connection = port.accept()) {
				assertThat(connection).as("a connection to the local port").isNull();
			}
		}
	}

	static Stream<Arguments> documentTypeDefinitionsWithALocalAddress() {
		return Stream.of(
				arguments("an external document type definition",
						"<!DOCTYPE invoker SYSTEM \"http://127.0.0.1:%d/invoker.dtd\">\n"
								+ "<invoker formatVersion=\"1\"/>\n"),
				arguments("an external document type definition with a public ID",
						"<!DOCTYPE invoker PUBLIC \"-//Example//DTD Invoker//EN\" \"http://127.0.0.1:%d/invoker.dtd\">\n"
								+ "<invoker formatVersion=\"1\"/>\n"),
				// The template is a format: %% gives the % of the parameter entity.
				arguments("an external parameter entity",
						"<!DOCTYPE invoker [<!ENTITY %% remote SYSTEM \"http://127.0.0.1:%d/remote.dtd\"> %%remote;]>\n"
								+ "<invoker formatVersion=\"1\"/>\n"),
				arguments("an external entity in the name of the invoker",
						"<!DOCTYPE invoker [<!ENTITY desk SYSTEM \"http://127.0.0.1:%d/desk.txt\">]>\n"
								+ "<invoker formatVersion=\"1\">\n"
								+ "  <name>&desk;</name>\n"
								+ "</invoker>\n"));
	}

	@Test
	void parseGivesNoErrorWhenTheXmlIs64LevelsDeep() {
		assertThat(parse(InvokerFiles.nested(64))).isEmpty();
	}

	@Test
	void parseGivesOneTooDeepErrorWithTheLineAndThePathOfTheElementAtLevel65WhenTheXmlIs65LevelsDeep() {
		assertThat(parse(InvokerFiles.nested(65))).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo(TOO_DEEP);
			assertThat(error.line()).isEqualTo(65);
			assertThat(error.path()).isEqualTo(InvokerFiles.nestedPath(65));
		});
	}

	@ParameterizedTest(name = "{0} levels")
	@ValueSource(ints = { 66, 1_000, 100_000 })
	void parseGivesOneTooDeepErrorWhenTheXmlIsMuchDeeperThan64Levels(int depth) {
		assertThat(parse(InvokerFiles.nested(depth))).singleElement().extracting(CheckError::code)
			.isEqualTo(TOO_DEEP);
	}

	@Test
	void parseGivesOneSyntaxErrorWithItsLineAndThePathOfTheOpenElementWhenAnEndTagIsWrong() {
		String element = InvokerFiles.marker();

		assertThat(parse(InvokerFiles.withWrongEndTag(element))).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo(SYNTAX_ERROR);
			assertThat(error.line()).isEqualTo(4);
			assertThat(error.path()).isEqualTo("/invoker/" + element);
		});
	}

	/**
	 * The last start tag before the error is the closed element {@code name}, and the error is in the start tag of
	 * {@code hint}, which never opens: the innermost open element is the root element.
	 */
	@Test
	void parseGivesOneSyntaxErrorWithThePathOfTheOpenParentWhenAStartTagIsBrokenAfterAClosedElement() {
		String file = "<invoker formatVersion=\"1\">\n"
				+ "  <description>A desk for tickets</description>\n"
				+ "  <name>Example Desk</name>\n"
				+ "  <hint a=>\n"
				+ "</invoker>\n";

		assertThat(parse(file)).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo(SYNTAX_ERROR);
			assertThat(error.line()).isEqualTo(4);
			assertThat(error.path()).isEqualTo("/invoker");
		});
	}

	@Test
	void parseGivesOnlyTheFirstSyntaxErrorWhenTheFileHasTwo() {
		String file = "<invoker formatVersion=\"1\">\n"
				+ "  <name>Example Desk</nam>\n"
				+ "  <hint>A hint</hin>\n"
				+ "</invoker>\n";

		assertThat(parse(file)).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo(SYNTAX_ERROR);
			assertThat(error.line()).isEqualTo(2);
			assertThat(error.path()).isEqualTo("/invoker/name");
		});
	}

	/** The message of the XML parser for an entity without a declaration names the entity. */
	@Test
	void parseKeepsNoTextOfTheXmlParserWhenTheMessageOfTheSyntaxErrorNamesAPartOfTheFile() {
		String entity = InvokerFiles.marker();
		String file = "<invoker formatVersion=\"1\">\n"
				+ "  <name>&" + entity + ";</name>\n"
				+ "</invoker>\n";

		List<CheckError> errors = parse(file);

		assertThat(errors).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo(SYNTAX_ERROR);
			assertThat(error.line()).isEqualTo(2);
			assertThat(error.path()).isEqualTo("/invoker/name");
		});
		assertThat(errors.toString()).as("the errors").doesNotContain(entity);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesWithAnErrorWhereNoElementIsOpen")
	void parseGivesOneSyntaxErrorWithoutAPathWhenNoElementIsOpen(String form, byte[] file) {
		assertThat(parser.parse(file)).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo(SYNTAX_ERROR);
			assertThat(error.path()).as("the element path where no element is open").isNull();
		});
	}

	/** An error before the root element opens, or after the root element closed. */
	static Stream<Arguments> filesWithAnErrorWhereNoElementIsOpen() {
		return Stream.of(
				arguments("an empty file", new byte[0]),
				arguments("a text without an element", ascii("Example Desk")),
				arguments("2 root elements", ascii("<invoker formatVersion=\"1\"/>\n<invoker formatVersion=\"1\"/>\n")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesThatAreNotWellFormed")
	void parseGivesOneSyntaxErrorWhenTheFileIsNotWellFormed(String form, byte[] file) {
		assertThat(parser.parse(file)).singleElement().extracting(CheckError::code).isEqualTo(SYNTAX_ERROR);
	}

	static Stream<Arguments> filesThatAreNotWellFormed() {
		return Stream.of(
				arguments("a root element without its end tag",
						ascii("<invoker formatVersion=\"1\">\n  <name>Example Desk</name>\n")),
				arguments("an attribute value without quotation marks",
						ascii("<invoker formatVersion=1>\n</invoker>\n")),
				arguments("a byte sequence that is not UTF-8",
						nameWith(new byte[] { (byte) 0xC3, (byte) 0x28 })),
				arguments("a NUL byte", nameWith(new byte[] { 0 })));
	}

	private List<CheckError> parse(String file) {
		return parser.parse(file.getBytes(StandardCharsets.UTF_8));
	}

	private static byte[] ascii(String text) {
		return text.getBytes(StandardCharsets.US_ASCII);
	}

	/** A file whose invoker name is the bytes. */
	private static byte[] nameWith(byte[] bytes) {
		var file = new ByteArrayOutputStream();
		file.writeBytes(ascii("<invoker formatVersion=\"1\">\n  <name>"));
		file.writeBytes(bytes);
		file.writeBytes(ascii("</name>\n</invoker>\n"));
		return file.toByteArray();
	}

}
