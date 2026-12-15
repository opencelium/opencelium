package io.opencelium.core.invoker.check;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import com.sun.management.ThreadMXBean;

import tools.jackson.databind.json.JsonMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.share.ShareService;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.LegacyInvokerFiles;
import io.opencelium.core.user.UsernameLookup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.BDDMockito.given;

/**
 * The check endpoint converts an old invoker file of OpenCelium 5, a file whose root element {@code invoker} has no
 * attribute {@code formatVersion}, and checks the converted invoker. The check result of each old file has
 * {@code "converted": true} and the conversion warnings, each with the line number and the element path of its old
 * part, its code and its fixed message, also when the converted invoker has errors. The result of a converted invoker
 * without an error holds the converted invoker. A result without a conversion warning has no field {@code warnings}.
 * The result of another file has no field {@code converted} and no warning.
 * <p>
 * An old operation that an item names becomes an authentication step. When it is the old test operation, the first
 * operation that a connector test can execute becomes the test operation, with a warning.
 * <p>
 * A converted invoker that breaks a rule of the check gets each error with the line number of its old part and the
 * element path in the converted invoker, also at an item or a parameter that the converter adds. A converted invoker
 * whose XML form is larger than the limit {@code invokers.max-size-mb} gets the error {@code invoker-too-large}
 * without a line number and without an element path, also when the old file is below the limit. A converted invoker
 * deeper than 64 levels gets the error {@code too-deep} with the line of its old part and the element path in the
 * converted invoker, also when the old file is not that deep. No log line holds a text of the old file.
 * <p>
 * When the {@code success} and the {@code fail} of an old operation have the same status, the converted operation has 1
 * response with the {@code success} body and an error condition for the field that only the {@code fail} body has.
 * The check service has no repository, so the check keeps nothing.
 * <p>
 * The slice is the slice of the check endpoint: the endpoint and each component of the check, and a mock of the read of
 * the settings that gives the limit 1 MB, without a security filter chain and without a tenant.
 */
@WebMvcTest(controllers = InvokerCheckController.class,
		// The application has no Spring Security user with a generated password, and the slice has none too.
		excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
		// The check has components that are not web components, and the slice has each of them.
		includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = "io\\.opencelium\\.core\\.invoker\\..*"),
		// The tenant filter needs the tenant runner, and the slice runs without filters.
		excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = "io\\.opencelium\\.core\\.tenant\\..*"))
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class LegacyCheckEndpointTest {

	private static final String PATH = "/api/invokers/check";

	private static final String MAX_SIZE = "invokers.max-size-mb";

	/** The limit of the slice, 1 MB: 1,048,576 bytes. */
	private static final int LIMIT_BYTES = 1_048_576;

	/**
	 * The number of private items with <code>{username:password}</code> in the old file above the limit: the old file
	 * has about 720,000 bytes, and the XML form of its converted invoker 1,430,000 bytes or more.
	 */
	private static final int COMPUTED_ITEMS = 10_000;

	/** The number of characters of the name of the private item of the old file whose converted items pass the limit. */
	private static final int LONG_NAME = 3_000;

	/** The number of pairs <code>{u:p}</code> in the text of that private item. */
	private static final int LONG_NAME_PAIRS = 10_000;

	/** The largest number of MB that the check of that file allocates in the thread of the request. */
	private static final long MAX_ALLOCATED_MB = 48;

	/**
	 * The number of parts of 1 letter in the text of the old array field of the file whose indexed fields pass the
	 * limit: the old file has about 1,000,700 bytes.
	 */
	private static final int ARRAY_PARTS = 500_000;

	/**
	 * The largest number of MB that the check of that file allocates in the thread of the request. The read of that
	 * file of about 1 MB, its structure check and the response alone allocate about 18 MB, measured on the machine where
	 * the test was written. The bound refuses a converter without the stop, which builds several hundred MB, and it
	 * leaves room for a converter that splits the whole text into its parts before it counts their bytes: about
	 * {@value #ARRAY_PARTS} short texts and their list.
	 */
	private static final long MAX_ARRAY_ALLOCATED_MB = 96;

	/** The number of child fields of the field {@code x} of the {@code success} body of the wide file. */
	private static final int WIDE_CHILDREN = 20_000;

	/** The number of fields {@code x} of the {@code fail} body of the wide file: the old file has about 781,000 bytes. */
	private static final int WIDE_FAIL_FIELDS = 10_000;

	/**
	 * The largest number of MB that the check of the wide file allocates in the thread of the request. On the machine
	 * where the test was written, the check of the same file without the fields of the {@code fail} body allocated
	 * about 64 MB: the read, the conversion, the check and the JSON form of the {@value #WIDE_CHILDREN} fields. A search
	 * that reads each object of the 2 bodies once adds a few MB to it, for the read of the {@code fail} fields and the
	 * names of 1 object. A search that collects the child fields of {@code x} again for each field {@code x} of the
	 * {@code fail} body allocated about 11 GB there.
	 */
	private static final long MAX_WIDE_ALLOCATED_MB = 160;

	/**
	 * The number of fields on the deepest level of each body of the file with the chain of long names: the old file has
	 * about 523,000 bytes. In the XML form of the converted invoker, each of these fields stands on its own line after an
	 * indent of 126 spaces, so the XML form has about 775,000 bytes, below the limit of 1 MB.
	 */
	private static final int CHAIN_LEAVES = 4_000;

	/**
	 * The largest number of MB that the check of the file with the chain allocates in the thread of the request. On the
	 * machine where the test was written, the check of the same file without the fields on the deepest level of the
	 * {@code fail} body allocated about 27 MB. A search that reads each object of the 2 bodies once adds a few MB to it,
	 * for the read of those fields and the names of 1 object. A search that writes the path of each field that both
	 * bodies have allocated about 0.7 GB there.
	 */
	private static final long MAX_CHAIN_ALLOCATED_MB = 96;

	/**
	 * The level of the body of a response in a converted invoker: {@code invoker}, {@code operations},
	 * {@code operation}, {@code responses}, {@code response} and {@code body}.
	 */
	private static final int RESPONSE_BODY_LEVEL = 6;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@MockitoBean
	SettingReader settings;

	/** The slice loads each bean of the package, also the invoker repository; the check reads no invoker. */
	@MockitoBean
	TenantDocuments tenantDocuments;

	/** The slice loads each bean of the package, also the invoker indexes, which create their index at the start. */
	@MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
	MongoTemplate mongo;

	/** The slice loads each bean of the package, also the invoker service, which reads the usernames of the owners. */
	@MockitoBean
	UsernameLookup users;

	/** The slice loads each bean of the package, also the invoker service, which asks the access control. */
	@MockitoBean
	ResourceAccess access;

	/** The slice loads each bean of the package, also the invoker service, which reads the icons of the invokers. */
	@MockitoBean
	SubjectIconService icons;

	/** The slice loads each bean of the package, also the access endpoints, which call the share service. */
	@MockitoBean
	ShareService shares;

	@Autowired
	MockMvcTester mvc;

	@BeforeEach
	void setTheLimitTo1Mb() {
		given(settings.integer(MAX_SIZE)).willReturn(1);
	}

	/**
	 * The converted invoker is the invoker of the file of format version 1 with equal content, and the icon gives the
	 * warning {@code icon-removed}. The text of the file is in the description, in the icon and in the default value of
	 * a public item.
	 */
	@Test
	void checkGivesTheConvertedInvokerWithConvertedTrueAndItsWarningsWhenTheFileIsAnOldInvokerFile(
			CapturedOutput output) {
		String text = InvokerFiles.marker();

		MvcTestResult check = check(LegacyInvokerFiles.invokerPart(text));

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		String result = "{ \"valid\": true, \"converted\": true, \"invoker\": "
				+ InvokerCheckRun.invokerOf(LegacyInvokerFiles.invokerPartConverted(text)) + ", \"warnings\": [ "
				+ "{ \"line\": " + LegacyInvokerFiles.ICON_LINE + ", \"path\": \"/invoker/icon\", "
				+ "\"code\": \"icon-removed\", \"message\": " + JSON.writeValueAsString(messageOf("icon-removed"))
				+ " } ] }";
		assertThat(check).bodyJson().isStrictlyEqualTo(result);
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	@Test
	void checkGivesTheFieldsConvertedAndWarningsOnlyWhenTheFileIsAnOldInvokerFile() {
		MvcTestResult old = check(LegacyInvokerFiles.invokerPart(""));
		MvcTestResult current = check(InvokerFiles.example());

		assertThat(old).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(old).bodyJson().extractingPath("$.warnings").asArray().isNotEmpty();
		assertThat(current).bodyJson().extractingPath("$.valid").isEqualTo(true);
		assertThat(current).bodyJson().doesNotHavePath("$.converted");
		assertThat(current).bodyJson().doesNotHavePath("$.warnings");
	}

	/** The old file of the example without its icon: the converted invoker is the same, and no part gives a warning. */
	@Test
	void checkGivesConvertedTrueWithoutTheFieldWarningsWhenTheOldFileHasNoPartWithAWarning() {
		String text = InvokerFiles.marker();
		String file = InvokerCheckRun.changed(LegacyInvokerFiles.invokerPart(text),
				"  <icon>desk" + text + ".png</icon>\n", "");

		MvcTestResult check = check(file);

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		String result = "{ \"valid\": true, \"converted\": true, \"invoker\": "
				+ InvokerCheckRun.invokerOf(LegacyInvokerFiles.invokerPartConverted(text)) + " }";
		assertThat(check).bodyJson().isStrictlyEqualTo(result);
	}

	/**
	 * The old file has the protected item {@code password} with a default value on the line 7 and the private item
	 * {@code secret} without a text on the line 9. The converter adds the computed item {@code tokenBasic} before the
	 * item {@code token} on the line 8, so {@code secret} is the item 5 of the converted config. The icon gives the
	 * warning {@code icon-removed}. The text of the file is in the description, in the icon and in the default value.
	 */
	@Test
	void checkGivesEachErrorWithTheLineOfItsOldPartAndThePathInTheConvertedInvokerWhenTheConvertedInvokerBreaksARule(
			CapturedOutput output) {
		String text = InvokerFiles.marker();

		MvcTestResult check = check(LegacyInvokerFiles.withItemErrors(text));

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertConvertedWithIconRemoved(check, LegacyInvokerFiles.ERROR_FILE_ICON_LINE);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().doesNotHavePath("$.invoker");
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(2);
		assertThat(check).bodyJson().extractingPath("$.errors[0].line").isEqualTo(7);
		assertThat(check).bodyJson().extractingPath("$.errors[0].path").isEqualTo("/invoker/config/item[2]");
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("item-value-not-allowed");
		assertThat(check).bodyJson().extractingPath("$.errors[0].message")
			.isEqualTo(CheckErrorCode.ITEM_VALUE_NOT_ALLOWED.message());
		assertThat(check).bodyJson().extractingPath("$.errors[1].line").isEqualTo(9);
		assertThat(check).bodyJson().extractingPath("$.errors[1].path").isEqualTo("/invoker/config/item[5]");
		assertThat(check).bodyJson().extractingPath("$.errors[1].code").isEqualTo("missing-item-text");
		assertThat(check).bodyJson().extractingPath("$.errors[1].message")
			.isEqualTo(CheckErrorCode.MISSING_ITEM_TEXT.message());
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The private item {@code token} on the line 6 has <code>{user:pass}</code>, and the file has no item {@code user}
	 * and no item {@code pass}. The added computed item {@code tokenBasic} stands between the items {@code url} and
	 * {@code token}, and it names 2 items that the config does not have: the check gives 1 error for its text. The text
	 * of the file is in the description and in the default value.
	 */
	@Test
	void checkGivesUnknownItemWithTheLineOfTheOldItemAndThePathOfTheAddedItemWhenTheAddedItemNamesNoItemOfTheConfig(
			CapturedOutput output) {
		String text = InvokerFiles.marker();

		MvcTestResult check = check(LegacyInvokerFiles.withUnknownItems(text));

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(check).bodyJson().as("the conversion warnings").doesNotHavePath("$.warnings");
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().doesNotHavePath("$.invoker");
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.errors[0].line").isEqualTo(6);
		assertThat(check).bodyJson().extractingPath("$.errors[0].path").isEqualTo("/invoker/config/item[2]");
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("unknown-item");
		assertThat(check).bodyJson().extractingPath("$.errors[0].message")
			.isEqualTo(CheckErrorCode.UNKNOWN_ITEM.message());
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * Each private item of the old file becomes 2 items, so the XML form of the converted invoker is above the limit of
	 * 1 MB, and the old file is below it. The icon gives the warning {@code icon-removed}. The text of the file is in
	 * the description and in the icon.
	 */
	@Test
	void checkGivesInvokerTooLargeWithoutLineAndPathWhenTheXmlFormOfTheConvertedInvokerIsAboveTheLimit(
			CapturedOutput output) {
		String text = InvokerFiles.marker();
		String file = LegacyInvokerFiles.withComputedItems(text, COMPUTED_ITEMS);
		assertThat(file.getBytes(StandardCharsets.UTF_8)).as("the bytes of the old file").hasSizeLessThan(LIMIT_BYTES);

		MvcTestResult check = check(file);

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertConvertedWithIconRemoved(check, LegacyInvokerFiles.ERROR_FILE_ICON_LINE);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().doesNotHavePath("$.invoker");
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("invoker-too-large");
		assertThat(check).bodyJson().extractingPath("$.errors[0].message")
			.isEqualTo(CheckErrorCode.INVOKER_TOO_LARGE.message());
		assertThat(check).bodyJson().as("the line number of the error").doesNotHavePath("$.errors[0].line");
		assertThat(check).bodyJson().as("the element path of the error").doesNotHavePath("$.errors[0].path");
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The private item has a name of {@value #LONG_NAME} characters and <code>{u:p}</code> {@value #LONG_NAME_PAIRS}
	 * times, in an old file of about 53,000 bytes. Without a stop, the converter makes {@value #LONG_NAME_PAIRS}
	 * computed items with names of {@value #LONG_NAME} characters and an old item with a text of 30 million characters:
	 * more than 100 MB before the check of the size, and more than 20 s on the machine where the test was written. The
	 * converter counts the bytes that it adds to the XML form and stops above the limit of 1 MB, so the check takes
	 * about 0.05 s, and its thread allocates less than {@value #MAX_ALLOCATED_MB} MB: the check of a small old file
	 * allocates about 8 MB. The request runs in the thread of the test, which the 2 bounds measure. The text of the file
	 * is in the description.
	 */
	@Test
	void checkGivesInvokerTooLargeWithinTheBoundsWhenTheConvertedItemsOfAnOldFileBelowTheLimitPassTheLimit(
			CapturedOutput output) {
		String text = InvokerFiles.marker();
		String file = LegacyInvokerFiles.withLongItemName(text, LONG_NAME, LONG_NAME_PAIRS);
		assertThat(file.getBytes(StandardCharsets.UTF_8)).as("the bytes of the old file").hasSizeLessThan(LIMIT_BYTES);
		ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		assertThat(threads.isThreadAllocatedMemoryEnabled()).as("the count of the allocated bytes of a thread").isTrue();
		long allocatedBefore = threads.getCurrentThreadAllocatedBytes();

		MvcTestResult check = assertTimeout(Duration.ofSeconds(5), () -> check(file));

		assertThat(threads.getCurrentThreadAllocatedBytes() - allocatedBefore).as("the bytes that the check allocated")
			.isLessThan(MAX_ALLOCATED_MB * 1_048_576L);
		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().doesNotHavePath("$.invoker");
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("invoker-too-large");
		assertThat(check).bodyJson().extractingPath("$.errors[0].message")
			.isEqualTo(CheckErrorCode.INVOKER_TOO_LARGE.message());
		assertThat(check).bodyJson().as("the line number of the error").doesNotHavePath("$.errors[0].line");
		assertThat(check).bodyJson().as("the element path of the error").doesNotHavePath("$.errors[0].path");
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The old test operation {@code login} on the line {@value LegacyInvokerFiles#LOGIN_LINE} gives the value of the
	 * private item {@code token} with <code>%{login.body.token}</code>, so it becomes an authentication step and the
	 * item becomes a step item. The GET operation {@code GetVM} has only a query parameter that is not required, so it
	 * becomes the test operation, with the warning {@code test-operation-changed} at the old test operation. The text of
	 * the file is in the description and in the endpoint of {@code GetVM}, as the value of the query pair {@code tag}.
	 * The expected file is read first, so that an error in it does not look like an error of the converter.
	 */
	@Test
	void checkGivesTheConvertedInvokerWithTestOperationChangedWhenTheOldTestOperationBecomesAnAuthenticationStep(
			CapturedOutput output) {
		String text = InvokerFiles.marker();
		String result = "{ \"valid\": true, \"converted\": true, \"invoker\": "
				+ InvokerCheckRun.invokerOf(LegacyInvokerFiles.withLoginStepConverted(text)) + ", \"warnings\": [ "
				+ "{ \"line\": " + LegacyInvokerFiles.LOGIN_LINE + ", \"path\": \"/invoker/operations/operation[1]\", "
				+ "\"code\": \"test-operation-changed\", \"message\": "
				+ JSON.writeValueAsString(messageOf("test-operation-changed")) + " } ] }";

		MvcTestResult check = check(LegacyInvokerFiles.withLoginStep(text));

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
		assertThat(check).bodyJson().isStrictlyEqualTo(result);
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The old test operation {@code GetVMDetails} stays the test operation, and <code>{VM}</code> in its endpoint on the
	 * line {@value LegacyInvokerFiles#TEST_ENDPOINT_LINE} becomes the path parameter {@code VM} without a default value,
	 * so the converted invoker breaks the rule that a connector test executes the test operation without input. The
	 * converter cannot give the parameter a value. The error has the line of the old endpoint and the element path of
	 * the parameter in the converted invoker. The text of the file is in the description and in a path segment of the
	 * endpoint, where it adds no parameter.
	 */
	@Test
	void checkGivesTheErrorWithTheLineOfTheOldEndpointAndTheConvertedPathWhenTheConvertedTestOperationBreaksARule(
			CapturedOutput output) {
		String text = InvokerFiles.marker();

		MvcTestResult check = check(LegacyInvokerFiles.withTestOperationPathParameter(text));

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(check).bodyJson().as("the conversion warnings").doesNotHavePath("$.warnings");
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().doesNotHavePath("$.invoker");
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.errors[0].line").isEqualTo(LegacyInvokerFiles.TEST_ENDPOINT_LINE);
		assertThat(check).bodyJson().extractingPath("$.errors[0].path")
			.isEqualTo("/invoker/operations/operation[1]/request/params/param[1]");
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("missing-test-default");
		assertThat(check).bodyJson().extractingPath("$.errors[0].message")
			.isEqualTo(CheckErrorCode.MISSING_TEST_DEFAULT.message());
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The text of the old array field has {@value #ARRAY_PARTS} parts of 1 letter between commas, in an old file of about
	 * 1,000,700 bytes, below the limit of 1 MB. Each part becomes an indexed field with more than 30 bytes in the XML
	 * form, so the XML form of the converted invoker has more than 15 MB. The converter counts the bytes of each indexed
	 * field and stops above the limit, so the check stays within the bound of 5 s, and its thread allocates less than
	 * {@value #MAX_ARRAY_ALLOCATED_MB} MB, also when it splits the whole text into its parts before it counts. Without
	 * the stop, the {@value #ARRAY_PARTS} indexed fields and their model would need several hundred MB: an estimate of
	 * some hundred bytes for each converted element and each field of the model. The request runs in the thread of the
	 * test, which the 2 bounds measure. The text of the file is in the description.
	 */
	@Test
	void checkGivesInvokerTooLargeWithinTheBoundsWhenTheIndexedFieldsOfAnOldArrayTextPassTheLimit(
			CapturedOutput output) {
		String text = InvokerFiles.marker();
		String file = LegacyInvokerFiles.withArrayText(text, ARRAY_PARTS);
		assertThat(file.getBytes(StandardCharsets.UTF_8)).as("the bytes of the old file").hasSizeLessThan(LIMIT_BYTES);
		ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		assertThat(threads.isThreadAllocatedMemoryEnabled()).as("the count of the allocated bytes of a thread").isTrue();
		long allocatedBefore = threads.getCurrentThreadAllocatedBytes();

		MvcTestResult check = assertTimeout(Duration.ofSeconds(5), () -> check(file));

		assertThat(threads.getCurrentThreadAllocatedBytes() - allocatedBefore).as("the bytes that the check allocated")
			.isLessThan(MAX_ARRAY_ALLOCATED_MB * 1_048_576L);
		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().doesNotHavePath("$.invoker");
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("invoker-too-large");
		assertThat(check).bodyJson().extractingPath("$.errors[0].message")
			.isEqualTo(CheckErrorCode.INVOKER_TOO_LARGE.message());
		assertThat(check).bodyJson().as("the line number of the error").doesNotHavePath("$.errors[0].line");
		assertThat(check).bodyJson().as("the element path of the error").doesNotHavePath("$.errors[0].path");
		assertThat(check).bodyJson().as("the conversion warnings").doesNotHavePath("$.warnings");
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The old array field {@code leaves} on the line {@value LegacyInvokerFiles#DEEP_ARRAY_LINE} is at the level 64, the
	 * deepest level that the XML reader accepts, so the old file has no error of its depth. The converted array field
	 * gets its {@code items} 1 level deeper, at the level 65, and the converted invoker has no other error. The error has
	 * the line of the old array field, which the {@code items} come from, and the element path of the {@code items}: the
	 * body of the first response is at the level 6, so the path has 1 field on each level from 7 to 64. The text of the
	 * file is in the description.
	 */
	@Test
	void checkGivesTooDeepWithTheLineOfTheOldArrayAndThePathOfItsItemsWhenAnOldArrayIsAtTheDepthLimit(
			CapturedOutput output) {
		String text = InvokerFiles.marker();
		String file = LegacyInvokerFiles.withDeepArray(text);
		assertThat(file.lines().toList().get(LegacyInvokerFiles.DEEP_ARRAY_LINE - 1)).as("the line of the old array")
			.contains("name=\"leaves\" type=\"array\"");
		assertThat(InvokerCheckRun.treeOf(file)).as("the element tree of the old file").isNotNull();
		String itemsPath = "/invoker/operations/operation[1]/responses/response[1]/body"
				+ "/field[1]".repeat(LegacyInvokerFiles.DEEP_ARRAY_LEVEL - RESPONSE_BODY_LEVEL) + "/items";

		MvcTestResult check = check(file);

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().doesNotHavePath("$.invoker");
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("too-deep");
		assertThat(check).bodyJson().extractingPath("$.errors[0].line").isEqualTo(LegacyInvokerFiles.DEEP_ARRAY_LINE);
		assertThat(check).bodyJson().extractingPath("$.errors[0].path").isEqualTo(itemsPath);
		assertThat(check).bodyJson().extractingPath("$.errors[0].message").isEqualTo(CheckErrorCode.TOO_DEEP.message());
		assertThat(check).bodyJson().as("the conversion warnings").doesNotHavePath("$.warnings");
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The {@code success} and the {@code fail} of the old operation have the status 200, and only the {@code fail} body
	 * has the field {@code error}. So the converted operation has 1 response with the {@code success} body and 1 error
	 * condition, and its JSON form is the JSON form of the expected file. The text of the file is in the description and
	 * in a default value of the request body. The expected file is read first, so that an error in it does not look like
	 * an error of the converter.
	 */
	@Test
	void checkGivesOneResponseWithAnErrorConditionWhenTheSuccessAndTheFailOfAnOldOperationHaveTheSameStatus(
			CapturedOutput output) {
		String text = InvokerFiles.marker();
		String result = "{ \"valid\": true, \"converted\": true, \"invoker\": "
				+ InvokerCheckRun.invokerOf(LegacyInvokerFiles.withSameStatusConverted(text)) + " }";

		MvcTestResult check = check(LegacyInvokerFiles.withSameStatus(text));

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses[0].errorIfs").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses[0].errorIfs[0].path")
			.isEqualTo("body.$.error");
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses[0].errorIfs[0].exists")
			.isEqualTo(true);
		assertThat(check).bodyJson().isStrictlyEqualTo(result);
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The {@code success} and the {@code fail} have the status 200. The {@code success} body has the object field
	 * {@code x} with {@value #WIDE_CHILDREN} child fields, and the {@code fail} body has {@value #WIDE_FAIL_FIELDS} object
	 * fields {@code x} without child fields, in an old file below the limit of 1 MB. So no field is only in the
	 * {@code fail} body: the converted operation has 1 response with the {@code success} body and no error condition, and
	 * the old {@code fail} gets the warning {@code error-condition-not-found}. The fields of the {@code fail} body are no
	 * part of the converted invoker, so their equal names give no error. A search that compares each field {@code x} of
	 * the {@code fail} body with all child fields of {@code x} in the {@code success} body again does
	 * {@value #WIDE_FAIL_FIELDS} × {@value #WIDE_CHILDREN} steps, and the bounds of 5 s and
	 * {@value #MAX_WIDE_ALLOCATED_MB} MB refuse it. The request runs in the thread of the test, which the 2 bounds
	 * measure. The text of the file is in the description.
	 */
	@Test
	void checkGivesErrorConditionNotFoundWithinTheBoundsWhenManyFailFieldsHaveTheNameOfASuccessFieldWithManyChildFields(
			CapturedOutput output) {
		String text = InvokerFiles.marker();
		String file = LegacyInvokerFiles.withWideSameStatus(text, WIDE_CHILDREN, WIDE_FAIL_FIELDS);
		assertThat(file.getBytes(StandardCharsets.UTF_8)).as("the bytes of the old file").hasSizeLessThan(LIMIT_BYTES);
		ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		assertThat(threads.isThreadAllocatedMemoryEnabled()).as("the count of the allocated bytes of a thread").isTrue();
		long allocatedBefore = threads.getCurrentThreadAllocatedBytes();

		MvcTestResult check = assertTimeout(Duration.ofSeconds(5), () -> check(file));

		assertThat(threads.getCurrentThreadAllocatedBytes() - allocatedBefore).as("the bytes that the check allocated")
			.isLessThan(MAX_WIDE_ALLOCATED_MB * 1_048_576L);
		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses[0].status").isEqualTo("200");
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses[0].schema.fields[0].name")
			.isEqualTo("x");
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses[0].schema.fields[0].fields")
			.asArray()
			.hasSize(WIDE_CHILDREN);
		assertThat(check).bodyJson().doesNotHavePath("$.invoker.operations[0].responses[0].errorIfs");
		assertErrorConditionNotFound(check, lineOf(file, "<fail "));
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	/**
	 * The {@code success} and the {@code fail} have the status 200 and the same body: an object field on each level
	 * from 7 to 63, each with a name of {@value #LONG_NAME} characters, and {@value #CHAIN_LEAVES} fields on the level
	 * 64, in an old file below the limit of 1 MB. So no field is only in the {@code fail} body: the converted operation
	 * has 1 response with the {@code success} body and no error condition, and the old {@code fail} gets the warning
	 * {@code error-condition-not-found}. The path of a field on the level 64 has about 171,000 characters, so a search
	 * that writes the path of each field that both bodies have copies about 0.7 GB, and the bounds of 5 s and
	 * {@value #MAX_CHAIN_ALLOCATED_MB} MB refuse it. The request runs in the thread of the test, which the 2 bounds
	 * measure. The text of the file is in the description.
	 */
	@Test
	void checkGivesErrorConditionNotFoundWithinTheBoundsWhenBothBodiesHaveManyFieldsBelowAChainOfLongNames(
			CapturedOutput output) {
		String text = InvokerFiles.marker();
		String file = LegacyInvokerFiles.withDeepSameStatus(text, LONG_NAME, CHAIN_LEAVES);
		assertThat(file.getBytes(StandardCharsets.UTF_8)).as("the bytes of the old file").hasSizeLessThan(LIMIT_BYTES);
		ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		assertThat(threads.isThreadAllocatedMemoryEnabled()).as("the count of the allocated bytes of a thread").isTrue();
		long allocatedBefore = threads.getCurrentThreadAllocatedBytes();

		MvcTestResult check = assertTimeout(Duration.ofSeconds(5), () -> check(file));

		assertThat(threads.getCurrentThreadAllocatedBytes() - allocatedBefore).as("the bytes that the check allocated")
			.isLessThan(MAX_CHAIN_ALLOCATED_MB * 1_048_576L);
		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.invoker.operations[0].responses[0].status").isEqualTo("200");
		assertThat(check).bodyJson().doesNotHavePath("$.invoker.operations[0].responses[0].errorIfs");
		assertErrorConditionNotFound(check, lineOf(file, "<fail "));
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	private MvcTestResult check(String file) {
		return mvc.post().uri(PATH).contentType(MediaType.APPLICATION_XML).content(file).exchange();
	}

	/**
	 * The check result has exactly 1 conversion warning: {@code error-condition-not-found} with the line of the old
	 * {@code fail} of the operation 1, its element path and its fixed message.
	 */
	private static void assertErrorConditionNotFound(MvcTestResult check, int failLine) {
		assertThat(check).bodyJson().extractingPath("$.warnings").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.warnings[0].line").isEqualTo(failLine);
		assertThat(check).bodyJson().extractingPath("$.warnings[0].path")
			.isEqualTo("/invoker/operations/operation[1]/response/fail");
		assertThat(check).bodyJson().extractingPath("$.warnings[0].code").isEqualTo("error-condition-not-found");
		assertThat(check).bodyJson().extractingPath("$.warnings[0].message")
			.isEqualTo(messageOf("error-condition-not-found"));
	}

	/** @return the line, from 1, of the 1 line of the file that holds the part */
	private static int lineOf(String file, String part) {
		List<String> lines = file.lines().toList();
		List<Integer> found = IntStream.range(0, lines.size()).filter(i -> lines.get(i).contains(part)).boxed().toList();
		assertThat(found).as("the lines with %s", part).hasSize(1);
		return found.getFirst() + 1;
	}

	/**
	 * The check result has {@code "converted": true} and exactly 1 conversion warning: {@code icon-removed} with the
	 * line of the icon, its element path and its fixed message.
	 */
	private static void assertConvertedWithIconRemoved(MvcTestResult check, int iconLine) {
		assertThat(check).bodyJson().extractingPath("$.converted").isEqualTo(true);
		assertThat(check).bodyJson().extractingPath("$.warnings").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.warnings[0].line").isEqualTo(iconLine);
		assertThat(check).bodyJson().extractingPath("$.warnings[0].path").isEqualTo("/invoker/icon");
		assertThat(check).bodyJson().extractingPath("$.warnings[0].code").isEqualTo("icon-removed");
		assertThat(check).bodyJson().extractingPath("$.warnings[0].message").isEqualTo(messageOf("icon-removed"));
	}

	/** @return the fixed message of the warning code with the text */
	private static String messageOf(String code) {
		return Arrays.stream(WarningCode.values())
			.filter(warning -> warning.code().equals(code))
			.findFirst()
			.orElseThrow(() -> new AssertionError("The warning codes have no code " + code + "."))
			.message();
	}

}
