package io.opencelium.core.invoker.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.LegacyInvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;

/**
 * An OpenCelium user uploads an old invoker file of OpenCelium 5, a file whose root element {@code invoker} has no
 * attribute {@code formatVersion}, to {@code POST /api/invokers}. Core converts the file and keeps the converted
 * invoker with the OpenCelium user as its owner. The item of an old file has its result of the upload,
 * {@code "converted": true} and the conversion warnings, each with the line number and the element path of its old
 * part, its code and its fixed message. The warning {@code name-in-use} is in the same list, after the conversion
 * warnings, without a line number and without an element path: also after the first 100 conversion warnings, the
 * largest number of them. An item without a warning has no field
 * {@code warnings}, and the item of a file of format version 1 has no field {@code converted}. A replace with an old
 * file gives the result {@code replaced} with the same fields. The download of the kept invoker gives the XML form of
 * the converted invoker, of format version 1.
 * <p>
 * Core keeps nothing of an old file whose converted invoker breaks a rule of the check: the item has the result
 * {@code invalid}, {@code "converted": true}, the conversion warnings, and each error with the line number of its old
 * part and the element path in the converted invoker. Core also keeps nothing of an old file below the limit of the
 * setting {@value #MAX_SIZE} whose converted invoker has an XML form above that limit: the item has exactly 1 error
 * {@code invoker-too-large}, without a line number and without an element path. No log line holds a text of an old
 * file, also with the log of the web layer at the level TRACE and the logs of the data access of Spring and of core at
 * the level DEBUG, as an operator can set them.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class LegacyUploadIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The invoker name of each old file of {@link LegacyInvokerFiles}. */
	private static final String LEGACY_DESK = "Legacy Desk";

	/** The element path of the icon of an old file, the old part of the warning {@code icon-removed}. */
	private static final String ICON_PATH = "/invoker/icon";

	/**
	 * The log of the web layer of Spring. At the level TRACE it writes the whole text form of each request body and
	 * each response body, and at DEBUG only its first 100 characters, so the test sets TRACE.
	 */
	private static final String WEB_LOGGER = "org.springframework.web";

	/**
	 * The loggers that an operator sets to DEBUG to follow a request: none of them may show a text of a file. The log
	 * of the MongoDB driver is not in the list, as in the log test of the upload.
	 */
	private static final List<String> DEBUG_LOGGERS = List.of("org.springframework.data.mongodb", "io.opencelium");

	private static final String MAX_SIZE = "invokers.max-size-mb";

	/** 1 MB of the setting {@value #MAX_SIZE}. */
	private static final int MB = 1_048_576;

	/**
	 * The number of private items with <code>{username:password}</code> in the old file above the limit of 1 MB: the
	 * old file has about 720,000 bytes, and the XML form of its converted invoker 1,430,000 bytes or more.
	 */
	private static final int COMPUTED_ITEMS = 10_000;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LegacyUploadIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The text of the file is in the description, in the icon and in the default value of a public item. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void uploadGivesCreatedWithConvertedTrueAndTheConversionWarningAndKeepsTheInvokerWhenTheFileIsAnOldInvokerFile(
			CapturedOutput output) throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();

		MvcTestResult upload = withTheLogsAtTraceAndDebug(() -> InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-desk.xml", LegacyInvokerFiles.invokerPart(marker))));

		assertThat(upload).hasStatusOk();
		List<String> keys = InvokerRequests.keysOf(upload);
		assertThat(keys).as("the invoker keys").hasSize(1);
		JSONAssert.assertEquals("[" + keptItem("legacy-desk.xml", keys.get(0), LEGACY_DESK, "created",
				iconRemoved(LegacyInvokerFiles.ICON_LINE)) + "]", LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
		Document stored = stored(keys.get(0));
		assertThat(stored).as("the document of the invoker key").isNotNull();
		assertThat(stored.get("owner")).as("the owner").isEqualTo(user.userId());
		assertThat(stored.get("tenantId")).as("the tenant").isEqualTo(TenantId.SELF_HOST.value());
		assertThat(stored.get("name")).as("the invoker name").isEqualTo(LEGACY_DESK);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(1L);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void downloadGivesTheXmlFormOfTheConvertedInvokerWithFormatVersion1WhenTheOwnerUploadedAnOldInvokerFile(
			CapturedOutput output) {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();
		String key = InvokerRequests.keysOf(InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-desk.xml", LegacyInvokerFiles.invokerPart(marker)))).get(0);

		MvcTestResult download = withTheLogsAtTraceAndDebug(
				() -> InvokerRequests.download(mvc, user.sessionJwt(), key));

		assertThat(download).as("the download").hasStatusOk();
		byte[] file = download.getResponse().getContentAsByteArray();
		assertThat(InvokerFileAssertions.document(file).getDocumentElement().getAttribute("formatVersion"))
			.as("the format version of the download").isEqualTo("1");
		InvokerFileAssertions.assertEqualContent("the download",
				bytes(LegacyInvokerFiles.invokerPartConverted(marker)), file);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * The second upload of the same old file has the invoker name of the first one, so its item has the conversion
	 * warning and then {@code name-in-use}, in the order of the changes.
	 */
	@Test
	void uploadGivesTheConversionWarningAndThenNameInUseInOneListWhenTheOwnerUploadsTheSameOldFileAgain()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String file = LegacyInvokerFiles.invokerPart(InvokerFiles.marker());
		String first = InvokerRequests.keysOf(InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-desk.xml", file))).get(0);

		MvcTestResult second = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-desk-copy.xml", file));

		String secondKey = InvokerRequests.keysOf(second).get(0);
		assertThat(secondKey).as("the invoker key of the second upload").isNotEqualTo(first);
		JSONAssert.assertEquals("[" + keptItem("legacy-desk-copy.xml", secondKey, LEGACY_DESK + "_2", "created",
				iconRemoved(LegacyInvokerFiles.ICON_LINE), nameInUse()) + "]", LoginRequests.bodyOf(second),
				JSONCompareMode.STRICT);
		assertThat(stored(first).get("name")).as("the invoker name of the first invoker").isEqualTo(LEGACY_DESK);
		assertThat(stored(secondKey).get("name")).as("the invoker name of the second invoker")
			.isEqualTo(LEGACY_DESK + "_2");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(2L);
	}

	/**
	 * The XML reader accepts a repeated element, so the old file can have 101 icons, on the lines 3 to 103: its
	 * conversion gives the largest number of conversion warnings, the first 100. The second upload of the file has the
	 * invoker name of the first one, so {@code name-in-use} comes on top of the 100 conversion warnings in the same
	 * list, as its last warning: a list cut at 100 warnings after the join would lose it.
	 */
	@Test
	void uploadGivesThe100ConversionWarningsAndThenNameInUseWhenTheOldFileHasMoreThan100PartsWithAWarningAndItsNameIsInUse()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String file = "<invoker>\n  <name>" + LEGACY_DESK + "</name>\n" + "  <icon>desk.png</icon>\n".repeat(101)
				+ "  <requiredData>\n    <item name=\"url\" visibility=\"public\"/>\n  </requiredData>\n"
				+ "  <operations/>\n</invoker>\n";
		assertThat(InvokerRequests.keysOf(InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-icons.xml", file)))).as("the invoker key of the first upload").hasSize(1);

		MvcTestResult second = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-icons-copy.xml", file));

		assertThat(second).hasStatusOk();
		String body = LoginRequests.bodyOf(second);
		Map<String, Object> item = JsonPath.read(body, "$[0]");
		assertThat(item).as("the item of the second upload").containsEntry("result", "created")
			.containsEntry("name", LEGACY_DESK + "_2")
			.containsEntry("converted", true);
		List<Map<String, Object>> warnings = JsonPath.read(body, "$[0].warnings");
		assertThat(warnings).as("the warnings of the item").hasSize(101);
		assertThat(warnings.subList(0, 100)).as("the conversion warnings")
			.allSatisfy(warning -> assertThat(warning).containsOnlyKeys("line", "path", "code", "message")
				.containsEntry("message", messageOf("icon-removed")))
			.extracting(warning -> warning.get("line"), warning -> warning.get("code"))
			.containsExactlyElementsOf(
					IntStream.rangeClosed(3, 102).mapToObj(line -> tuple(line, "icon-removed")).toList());
		assertThat(warnings.get(100)).as("the last warning")
			.containsOnly(entry("code", "name-in-use"), entry("message", messageOf("name-in-use")));
	}

	/** The 2 old files differ in their text, so the download shows which file the invoker holds. */
	@Test
	void uploadWithReplaceGivesReplacedWithConvertedTrueAndTheConversionWarningWhenAnOldFileHasTheNameOfAnInvoker()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-desk.xml", LegacyInvokerFiles.invokerPart(InvokerFiles.marker()))))
			.get(0);
		String text = InvokerFiles.marker();

		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-desk-v2.xml", LegacyInvokerFiles.invokerPart(text)));

		assertThat(replace).hasStatusOk();
		JSONAssert.assertEquals("[" + keptItem("legacy-desk-v2.xml", key, LEGACY_DESK, "replaced",
				iconRemoved(LegacyInvokerFiles.ICON_LINE)) + "]", LoginRequests.bodyOf(replace),
				JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(1L);
		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), key);
		assertThat(download).as("the download of the replaced invoker").hasStatusOk();
		InvokerFileAssertions.assertEqualContent("the download of the replaced invoker",
				bytes(LegacyInvokerFiles.invokerPartConverted(text)), download.getResponse().getContentAsByteArray());
	}

	/** The old file of the example without its icon: no part gives a conversion warning. */
	@Test
	void uploadGivesTheFieldConvertedOnlyInTheItemOfTheOldFileWithoutTheFieldWarningsWhenTheOldFileHasNoPartWithAWarning()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String text = InvokerFiles.marker();
		String old = InvokerCheckRun.changed(LegacyInvokerFiles.invokerPart(text),
				"  <icon>desk" + text + ".png</icon>\n", "");

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()),
				InvokerRequests.xmlFile("legacy-desk.xml", old));

		assertThat(upload).hasStatusOk();
		List<String> keys = InvokerRequests.keysOf(upload);
		assertThat(keys).as("the invoker keys").hasSize(2);
		JSONAssert.assertEquals("[" + UploadItems.created("desk.xml", keys.get(0), "Example Desk") + ", "
				+ keptItem("legacy-desk.xml", keys.get(1), LEGACY_DESK, "created") + "]", LoginRequests.bodyOf(upload),
				JSONCompareMode.STRICT);
	}

	/**
	 * The old file has the protected item {@code password} with a default value on the line 7 and the private item
	 * {@code secret} without a text on the line 9. The converter adds the computed item {@code tokenBasic} before the
	 * item {@code token} on the line 8, so {@code secret} is the item 5 of the converted config. The text of the file
	 * is in the description, in the icon and in the default value.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void uploadGivesInvalidWithConvertedTrueAndEachErrorWithTheLineOfItsOldPartAndKeepsNothingWhenTheConvertedInvokerBreaksARule(
			CapturedOutput output) throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();

		MvcTestResult upload = withTheLogsAtTraceAndDebug(() -> InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("legacy-errors.xml", LegacyInvokerFiles.withItemErrors(marker))));

		assertThat(upload).hasStatusOk();
		JSONAssert.assertEquals("[" + invalidItem("legacy-errors.xml",
				List.of(iconRemoved(LegacyInvokerFiles.ERROR_FILE_ICON_LINE)),
				List.of(error(7, "/invoker/config/item[2]", CheckErrorCode.ITEM_VALUE_NOT_ALLOWED),
						error(9, "/invoker/config/item[5]", CheckErrorCode.MISSING_ITEM_TEXT)))
				+ "]", LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * Each private item of the old file becomes 2 items, so the XML form of the converted invoker is above the limit of
	 * 1 MB, and the old file is below it. The icon gives the warning {@code icon-removed}. The text of the file is in
	 * the description and in the icon.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void uploadGivesInvalidWithConvertedTrueAndOnlyInvokerTooLargeAndKeepsNothingWhenTheConvertedInvokerIsAboveTheLimit(
			CapturedOutput output) throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String marker = InvokerFiles.marker();
		String file = LegacyInvokerFiles.withComputedItems(marker, COMPUTED_ITEMS);
		assertThat(bytes(file)).as("the bytes of the old file").hasSizeLessThan(MB);
		MvcTestResult upload;
		try {
			changeTheLimitTo1Mb(admin);
			upload = withTheLogsAtTraceAndDebug(() -> InvokerRequests.upload(mvc, user.sessionJwt(),
					InvokerRequests.xmlFile("legacy-large.xml", file)));
		}
		finally {
			resetTheLimit(admin);
		}

		assertThat(upload).hasStatusOk();
		JSONAssert.assertEquals("[" + invalidItem("legacy-large.xml",
				List.of(iconRemoved(LegacyInvokerFiles.ERROR_FILE_ICON_LINE)),
				List.of(fileError(CheckErrorCode.INVOKER_TOO_LARGE))) + "]", LoginRequests.bodyOf(upload),
				JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * The item of a kept invoker of an old file: the file name, the invoker key, the invoker name, the result,
	 * {@code "converted": true} and the warnings in their order, and nothing more; without the field {@code warnings}
	 * when there is no warning.
	 */
	private static String keptItem(String file, String key, String name, String result, String... warnings) {
		return "{ \"file\": \"" + file + "\", \"key\": \"" + key + "\", \"name\": \"" + name + "\", \"result\": \""
				+ result + "\", \"converted\": true" + warningsField(List.of(warnings)) + " }";
	}

	/**
	 * The item of an old file that core does not keep: the file name, {@code invalid}, {@code "converted": true}, the
	 * warnings and the errors in their order, and nothing more.
	 */
	private static String invalidItem(String file, List<String> warnings, List<String> errors) {
		return "{ \"file\": \"" + file + "\", \"result\": \"invalid\", \"converted\": true" + warningsField(warnings)
				+ ", \"errors\": [ " + String.join(", ", errors) + " ] }";
	}

	private static String warningsField(List<String> warnings) {
		return warnings.isEmpty() ? "" : ", \"warnings\": [ " + String.join(", ", warnings) + " ]";
	}

	/** The warning {@code icon-removed} with the line of the icon, its element path and its fixed message. */
	private static String iconRemoved(int line) {
		return "{ \"line\": " + line + ", \"path\": \"" + ICON_PATH + "\", \"code\": \"icon-removed\", \"message\": "
				+ JSON.writeValueAsString(messageOf("icon-removed")) + " }";
	}

	/** The warning {@code name-in-use} with its fixed message, without a line number and without an element path. */
	private static String nameInUse() {
		return "{ \"code\": \"name-in-use\", \"message\": " + JSON.writeValueAsString(messageOf("name-in-use"))
				+ " }";
	}

	/** An error of the check with its line number, its element path, its code and its fixed message. */
	private static String error(int line, String path, CheckErrorCode code) {
		return "{ \"line\": " + line + ", \"path\": \"" + path + "\", \"code\": \"" + code.code() + "\", \"message\": "
				+ JSON.writeValueAsString(code.message()) + " }";
	}

	/** An error about the whole file: its code and its fixed message, without a line number and an element path. */
	private static String fileError(CheckErrorCode code) {
		return "{ \"code\": \"" + code.code() + "\", \"message\": " + JSON.writeValueAsString(code.message()) + " }";
	}

	/** @return the fixed message of the warning code with the text */
	private static String messageOf(String code) {
		return Arrays.stream(WarningCode.values())
			.filter(warning -> warning.code().equals(code))
			.findFirst()
			.orElseThrow(() -> new AssertionError("The warning codes have no code " + code + "."))
			.message();
	}

	private Document stored(String key) {
		return mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
	}

	private long keptInvokersOf(LoggedInUser user) {
		return mongo.getCollection(COLLECTION).countDocuments(new Document("owner", user.userId()));
	}

	private void changeTheLimitTo1Mb(String admin) {
		MvcTestResult change = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(MAX_SIZE, "1"));
		assertThat(change).as("the change of the limit to 1 MB").hasStatusOk();
	}

	/** Removes the value of the limit from the database, so that the default applies to the other tests again. */
	private void resetTheLimit(String admin) {
		MvcTestResult reset = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(MAX_SIZE, "null"));
		assertThat(reset).as("the reset of the limit").hasStatusOk();
	}

	/**
	 * Runs the action with the log of the web layer at the level TRACE and the logs of the data access of Spring and of
	 * core at the level DEBUG, as an operator can set them, and sets the levels of before again after the action.
	 */
	private static <T> T withTheLogsAtTraceAndDebug(Supplier<T> action) {
		Map<String, LogLevel> levels = new LinkedHashMap<>();
		levels.put(WEB_LOGGER, LogLevel.TRACE);
		DEBUG_LOGGERS.forEach(logger -> levels.put(logger, LogLevel.DEBUG));
		LoggingSystem logging = LoggingSystem.get(LegacyUploadIntegrationTest.class.getClassLoader());
		Map<String, LogLevel> configured = new LinkedHashMap<>();
		levels.keySet().forEach(logger -> configured.put(logger,
				logging.getLoggerConfiguration(logger).getConfiguredLevel()));
		try {
			levels.forEach(logging::setLogLevel);
			levels.forEach((logger, level) -> assertThat(logging.getLoggerConfiguration(logger).getEffectiveLevel())
				.as("the level of the log %s", logger).isEqualTo(level));
			return action.get();
		}
		finally {
			configured.forEach(logging::setLogLevel);
		}
	}

	private static byte[] bytes(String file) {
		return file.getBytes(StandardCharsets.UTF_8);
	}

}
