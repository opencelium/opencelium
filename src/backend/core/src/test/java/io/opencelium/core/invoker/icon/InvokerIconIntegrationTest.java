package io.opencelium.core.invoker.icon;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.IconRequests.INVOKERS;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The icon of an invoker at {@code /api/icons/invokers/{key}}, where the ID is the invoker key. An OpenCelium user
 * with the access level {@code view} on the invoker reads the icon, and an OpenCelium user with {@code edit} sets and
 * removes it.
 * <p>
 * An OpenCelium user with {@code edit} sets the icon with {@code PUT} and a PNG body, and the response gives the
 * fingerprint in the field {@code icon}. The list {@code GET /api/invokers} and the read
 * {@code GET /api/invokers/{key}} then give that fingerprint in their field {@code icon}, to the owner and to the
 * OpenCelium user with {@code edit}. The set and the removal of the icon are no change of the invoker: they have no
 * header {@code If-Match}, and the read of the invoker keeps its revision number in the header {@code ETag} and its
 * JSON form, apart from the field {@code icon}. No log line holds a part of the upload or of the kept PNG, in base64,
 * in hexadecimal or as the numbers of its bytes, also with the log of the web layer at the level TRACE and the logs of
 * the data access of Spring and of core at the level DEBUG, as an operator can set them.
 * <p>
 * An OpenCelium user with {@code view} reads the icon: the PNG, with the media type {@code image/png} and the
 * fingerprint as a strong {@code ETag}. An invoker without an icon gives 404 {@code icon-not-found}.
 * <p>
 * An OpenCelium user with {@code edit} removes the icon with {@code DELETE}. The response is 204, also for an invoker
 * without an icon. After it, the field {@code icon} of the list and of the read is {@code null}, and the read of the
 * icon gives 404.
 * <p>
 * The delete of an invoker, alone or in a list, also deletes its icon: the {@code icons} collection then holds no icon
 * document of the invoker. The icon document of an invoker has the document ID {@code invokers:} and the invoker key.
 * The icon of an invoker that the delete does not name stays. An upload with {@code replace=true} and a change of the
 * invoker keep the icon, because the invoker keeps its invoker key. The XML file of a download holds no icon: it is
 * the file of the download before the set.
 * <p>
 * An OpenCelium user with {@code view} gets 403 {@code access-denied} for a set and for a removal, and the icon stays.
 * Without an access level on the invoker, the read, the set and the removal give the response of an invoker key that
 * no invoker has: 404 {@code icon-not-found}. Core examines the access before the body: a GIF body of 6 MB, above the
 * size limit and in a format that core does not read, gets 403 from an OpenCelium user with {@code view} and 404 from
 * an OpenCelium user without an access level.
 * <p>
 * The owner shares an invoker with {@code PUT /api/invokers/{key}/access}. Each test logs in its own new OpenCelium
 * users with the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerIconIntegrationTest {

	private static final String ICONS = "icons";

	private static final String INVOKER_COLLECTION = "invokers";

	/** The start of the document ID of the icon of an invoker: the kind and a colon, before the invoker key. */
	private static final String ICON_ID_PREFIX = INVOKERS + ":";

	/** The form of a fingerprint: 22 characters of base64url, without padding. */
	private static final String FINGERPRINT_FORM = "[A-Za-z0-9_-]{22}";

	private static final String VIEW = "view";

	private static final String EDIT = "edit";

	/** The size of a body above the limit of an upload, 5 MB. */
	private static final int SIX_MEGABYTES = 6 * 1_048_576;

	/**
	 * The log of the web layer of Spring. At the level TRACE it writes the whole text form of each request body and
	 * each response body, and at DEBUG only its first 100 characters, so the test sets TRACE.
	 */
	private static final String WEB_LOGGER = "org.springframework.web";

	/** The loggers that an operator sets to DEBUG to follow a request. The command log of the driver is not in it. */
	private static final List<String> DEBUG_LOGGERS = List.of("org.springframework.data.mongodb", "io.opencelium");

	/**
	 * The number of bytes at the start of an image that the test looks for in the log. 48 bytes are 64 characters of
	 * base64 without padding, so the base64 text of the whole image starts with the base64 text of these bytes.
	 */
	private static final int LOGGED_BYTES = 48;

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerIconIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	// The set of the icon.

	@Test
	void putGivesTheFingerprintAndTheListAndTheReadShowItWhenAUserWithEditSetsTheIcon() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser editor = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		share(owner, key, editor, EDIT);

		MvcTestResult put = IconRequests.putPng(mvc, editor.sessionJwt(), INVOKERS, key, ImageFiles.png(2000, 1000));

		assertThat(put).as("the set of the icon").hasStatusOk();
		String fingerprint = IconRequests.fingerprintOf(put);
		assertThat(fingerprint).as("the fingerprint").matches(FINGERPRINT_FORM);
		assertThat(listedIconOf(editor, key)).as("the icon in the list of the user with edit").isEqualTo(fingerprint);
		assertThat(listedIconOf(owner, key)).as("the icon in the list of the owner").isEqualTo(fingerprint);
		assertThat(readIconOf(editor, key)).as("the icon in the read of the user with edit").isEqualTo(fingerprint);
		assertThat(readIconOf(owner, key)).as("the icon in the read of the owner").isEqualTo(fingerprint);
		MvcTestResult get = IconRequests.get(mvc, owner.sessionJwt(), INVOKERS, key);
		assertThat(get).as("the read of the icon").hasStatusOk();
		assertThat(get).headers().hasValue(HttpHeaders.ETAG, "\"" + fingerprint + "\"");
	}

	@Test
	void putAndDeleteKeepTheRevisionNumberAndTheJsonFormWhenTheOwnerSetsAndRemovesTheIcon() throws JSONException {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, key);

		String fingerprint = setAnIcon(owner, key).fingerprint();
		InvokerChanges.Read withIcon = InvokerChanges.read(mvc, owner, key);
		assertThat(IconRequests.delete(mvc, owner.sessionJwt(), INVOKERS, key)).as("the removal of the icon")
			.hasStatus(HttpStatus.NO_CONTENT);
		InvokerChanges.Read withoutIcon = InvokerChanges.read(mvc, owner, key);

		assertThat(withIcon.etag()).as("the header ETag of the read after the set").isEqualTo(before.etag());
		assertThat(withoutIcon.etag()).as("the header ETag of the read after the removal").isEqualTo(before.etag());
		JSONAssert.assertEquals("the read after the set", InvokerChanges.withIcon(before.body(), fingerprint),
				withIcon.body(), JSONCompareMode.STRICT);
		JSONAssert.assertEquals("the read after the removal", InvokerChanges.withIcon(before.body(), null),
				withoutIcon.body(), JSONCompareMode.STRICT);
	}

	/** The test looks for the upload and for the kept PNG, each in the forms of a log line. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void putAndGetWriteNoPartOfTheImageToTheLogWhenTheLogsAreAtTraceAndDebug(CapturedOutput output) {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		byte[] upload = ImageFiles.png(2000, 1000, 7);

		byte[] kept = withTheLogsAtTraceAndDebug(() -> {
			MvcTestResult put = IconRequests.putPng(mvc, owner.sessionJwt(), INVOKERS, key, upload);
			assertThat(put).as("the set of the icon").hasStatusOk();
			assertThat(InvokerRequests.list(mvc, owner.sessionJwt())).as("the list").hasStatusOk();
			assertThat(InvokerRequests.read(mvc, owner.sessionJwt(), key)).as("the read of the invoker").hasStatusOk();
			MvcTestResult get = IconRequests.get(mvc, owner.sessionJwt(), INVOKERS, key);
			assertThat(get).as("the read of the icon").hasStatusOk();
			return get.getResponse().getContentAsByteArray();
		});

		String log = output.getAll();
		assertNoPartInTheLog(log, "the upload", upload);
		assertNoPartInTheLog(log, "the kept PNG", kept);
	}

	// The read of the icon.

	@Test
	void getGivesThePngWithTheFingerprintAsEtagWhenAUserWithViewReadsTheIcon() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser viewer = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		share(owner, key, viewer, VIEW);
		Icon icon = setAnIcon(owner, key);

		MvcTestResult get = IconRequests.get(mvc, viewer.sessionJwt(), INVOKERS, key);

		assertThat(get).hasStatusOk().hasContentType(MediaType.IMAGE_PNG);
		assertThat(get).headers().hasValue(HttpHeaders.ETAG, "\"" + icon.fingerprint() + "\"");
		byte[] png = get.getResponse().getContentAsByteArray();
		assertThat(png).as("the PNG of the icon").isEqualTo(icon.png());
		assertThat(ImageFiles.isPng(png)).as("the signature of a PNG file").isTrue();
		BufferedImage image = ImageFiles.read(png);
		assertThat(image.getWidth()).as("the width").isEqualTo(256);
		assertThat(image.getHeight()).as("the height").isEqualTo(128);
		assertThat(listedIconOf(viewer, key)).as("the icon in the list of the user with view")
			.isEqualTo(icon.fingerprint());
		assertThat(readIconOf(viewer, key)).as("the icon in the read of the user with view")
			.isEqualTo(icon.fingerprint());
	}

	@Test
	void getGivesIconNotFoundWhenTheInvokerHasNoIcon() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser viewer = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		share(owner, key, viewer, VIEW);

		LoginRequests.assertProblem(IconRequests.get(mvc, owner.sessionJwt(), INVOKERS, key), HttpStatus.NOT_FOUND,
				"icon-not-found");
		LoginRequests.assertProblem(IconRequests.get(mvc, viewer.sessionJwt(), INVOKERS, key), HttpStatus.NOT_FOUND,
				"icon-not-found");
	}

	// The removal of the icon.

	@Test
	void deleteGivesNoContentAndTheIconIsNullWhenAUserWithEditRemovesTheIcon() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser editor = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		share(owner, key, editor, EDIT);
		setAnIcon(owner, key);

		MvcTestResult delete = IconRequests.delete(mvc, editor.sessionJwt(), INVOKERS, key);

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		LoginRequests.assertProblem(IconRequests.get(mvc, owner.sessionJwt(), INVOKERS, key), HttpStatus.NOT_FOUND,
				"icon-not-found");
		assertThat(listedIconOf(owner, key)).as("the icon in the list of the owner").isNull();
		assertThat(listedIconOf(editor, key)).as("the icon in the list of the user with edit").isNull();
		assertThat(readIconOf(owner, key)).as("the icon in the read of the owner").isNull();
	}

	@Test
	void deleteGivesNoContentWhenTheInvokerHasNoIcon() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser editor = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		share(owner, key, editor, EDIT);

		assertThat(IconRequests.delete(mvc, editor.sessionJwt(), INVOKERS, key)).as("the removal of the user with edit")
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(IconRequests.delete(mvc, owner.sessionJwt(), INVOKERS, key)).as("the removal of the owner")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	// The icon of a deleted, replaced, changed or downloaded invoker.

	@Test
	void deleteInvokerDeletesItsIconWhenTheOwnerDeletesTheInvoker() {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		setAnIcon(owner, key);
		assertThat(storedIconsOf(key)).as("the icon documents of the invoker before the delete").isEqualTo(1L);

		MvcTestResult delete = InvokerRequests.delete(mvc, owner.sessionJwt(), key);

		assertThat(delete).as("the delete of the invoker").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedIconsOf(key)).as("the icon documents of the invoker after the delete").isZero();
		LoginRequests.assertProblem(IconRequests.get(mvc, owner.sessionJwt(), INVOKERS, key), HttpStatus.NOT_FOUND,
				"icon-not-found");
	}

	@Test
	void deleteInvokerListDeletesTheIconOfEachInvokerOfTheListWhenTheOwnerDeletesTheList() {
		LoggedInUser owner = logInANewUser();
		String desk = InvokerChanges.uploadExample(mvc, owner);
		String tracker = InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());
		String tokenDesk = InvokerChanges.upload(mvc, owner, "token-desk.xml", InvokerFiles.authenticationExample());
		setAnIcon(owner, desk);
		setAnIcon(owner, tracker);
		Icon kept = setAnIcon(owner, tokenDesk);
		for (String key : List.of(desk, tracker, tokenDesk)) {
			assertThat(storedIconsOf(key)).as("the icon documents of the invoker %s before the delete", key)
				.isEqualTo(1L);
		}

		MvcTestResult delete = InvokerRequests.deleteList(mvc, owner.sessionJwt(), desk, tracker);

		assertThat(delete).as("the delete of the list").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedIconsOf(desk)).as("the icon documents of the first deleted invoker").isZero();
		assertThat(storedIconsOf(tracker)).as("the icon documents of the second deleted invoker").isZero();
		assertThat(storedIconsOf(tokenDesk)).as("the icon documents of the invoker outside the list").isEqualTo(1L);
		assertTheIconStays(owner, tokenDesk, kept);
	}

	@Test
	void uploadWithReplaceKeepsTheIconWhenTheOwnerReplacesTheInvoker() {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		Icon icon = setAnIcon(owner, key);

		MvcTestResult upload = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()));

		assertThat(InvokerRequests.keysOf(upload)).as("the invoker key of the replaced invoker").containsExactly(key);
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(upload), "$[*].result"))
			.as("the result of the upload").containsExactly("replaced");
		assertTheIconStays(owner, key, icon);
		assertThat(listedIconOf(owner, key)).as("the icon in the list").isEqualTo(icon.fingerprint());
		assertThat(readIconOf(owner, key)).as("the icon in the read").isEqualTo(icon.fingerprint());
	}

	@Test
	void changeKeepsTheIconWhenTheOwnerChangesTheInvoker() {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		Icon icon = setAnIcon(owner, key);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), "The tickets of the help desk."));

		assertThat(change).as("the change of the invoker").hasStatusOk();
		assertTheIconStays(owner, key, icon);
		assertThat(readIconOf(owner, key)).as("the icon in the read").isEqualTo(icon.fingerprint());
	}

	@Test
	void downloadGivesTheFileWithoutTheIconWhenTheInvokerHasAnIcon() {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		byte[] withoutIcon = downloadOf(owner, key);
		Icon icon = setAnIcon(owner, key);

		byte[] withIcon = downloadOf(owner, key);

		assertThat(withIcon).as("the XML file of the invoker with an icon").isEqualTo(withoutIcon);
		assertThat(new String(withIcon, StandardCharsets.UTF_8)).as("the text of the XML file")
			.doesNotContain(icon.fingerprint());
	}

	// The refused requests.

	@Test
	void putAndDeleteGiveAccessDeniedAndKeepTheIconWhenTheUserHasView() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser viewer = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		share(owner, key, viewer, VIEW);
		Icon icon = setAnIcon(owner, key);

		MvcTestResult put = IconRequests.putPng(mvc, viewer.sessionJwt(), INVOKERS, key, ImageFiles.png(100, 50));
		MvcTestResult delete = IconRequests.delete(mvc, viewer.sessionJwt(), INVOKERS, key);

		LoginRequests.assertProblem(put, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, "access-denied");
		assertTheIconStays(owner, key, icon);
	}

	/**
	 * The test compares each response of the OpenCelium user without an access level with the response to the same
	 * request after the invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void requestGivesTheResponseOfAnUnknownInvokerKeyWhenTheUserHasNoAccessLevel() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser stranger = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		Icon icon = setAnIcon(owner, key);
		byte[] png = ImageFiles.png(100, 50);

		MvcTestResult get = IconRequests.get(mvc, stranger.sessionJwt(), INVOKERS, key);
		MvcTestResult put = IconRequests.putPng(mvc, stranger.sessionJwt(), INVOKERS, key, png);
		MvcTestResult delete = IconRequests.delete(mvc, stranger.sessionJwt(), INVOKERS, key);

		assertTheIconStays(owner, key, icon);
		removeInvoker(key);
		assertSameResponse("the read", get, IconRequests.get(mvc, stranger.sessionJwt(), INVOKERS, key));
		assertSameResponse("the set", put, IconRequests.putPng(mvc, stranger.sessionJwt(), INVOKERS, key, png));
		assertSameResponse("the removal", delete, IconRequests.delete(mvc, stranger.sessionJwt(), INVOKERS, key));
	}

	@Test
	void putGivesAccessDeniedBeforeTheLimitsWhenAUserWithViewSendsAGifOf6Mb() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser viewer = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		share(owner, key, viewer, VIEW);

		MvcTestResult put = IconRequests.put(mvc, viewer.sessionJwt(), INVOKERS, key, MediaType.IMAGE_GIF_VALUE,
				gifOf6Mb());

		LoginRequests.assertProblem(put, HttpStatus.FORBIDDEN, "access-denied");
	}

	@Test
	void putGivesIconNotFoundBeforeTheLimitsWhenAUserWithoutAnAccessLevelSendsAGifOf6Mb() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser stranger = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		byte[] gif = gifOf6Mb();

		MvcTestResult put = IconRequests.put(mvc, stranger.sessionJwt(), INVOKERS, key, MediaType.IMAGE_GIF_VALUE, gif);
		MvcTestResult putForAnUnknownKey = IconRequests.put(mvc, stranger.sessionJwt(), INVOKERS, unknownKey(),
				MediaType.IMAGE_GIF_VALUE, gif);

		LoginRequests.assertProblem(put, HttpStatus.NOT_FOUND, "icon-not-found");
		LoginRequests.assertProblem(putForAnUnknownKey, HttpStatus.NOT_FOUND, "icon-not-found");
	}

	/** Sets a 2000 × 1000 PNG as the icon of the invoker, and reads the kept PNG. */
	private Icon setAnIcon(LoggedInUser user, String key) {
		String fingerprint = IconRequests.setInvokerIcon(mvc, user.sessionJwt(), key, ImageFiles.png(2000, 1000));
		MvcTestResult get = IconRequests.get(mvc, user.sessionJwt(), INVOKERS, key);
		assertThat(get).as("the read of the new icon").hasStatusOk();
		return new Icon(fingerprint, get.getResponse().getContentAsByteArray());
	}

	/** The read of the OpenCelium user gives the PNG and the fingerprint of the icon. */
	private void assertTheIconStays(LoggedInUser user, String key, Icon icon) {
		MvcTestResult get = IconRequests.get(mvc, user.sessionJwt(), INVOKERS, key);
		assertThat(get).as("the read of the icon").hasStatusOk();
		assertThat(get).headers().hasValue(HttpHeaders.ETAG, "\"" + icon.fingerprint() + "\"");
		assertThat(get.getResponse().getContentAsByteArray()).as("the PNG of the icon").isEqualTo(icon.png());
	}

	/**
	 * The value of the field {@code icon} of the item of the invoker in the list of the OpenCelium user: the
	 * fingerprint, or {@code null}.
	 */
	private Object listedIconOf(LoggedInUser user, String key) {
		MvcTestResult list = InvokerRequests.list(mvc, user.sessionJwt());
		assertThat(list).as("the list").hasStatusOk();
		List<Map<String, Object>> items = JsonPath.read(LoginRequests.bodyOf(list), "$[?(@.key == '" + key + "')]");
		assertThat(items).as("the items of the list with the invoker key").hasSize(1);
		assertThat(items.get(0)).as("the fields of the item").containsKey(InvokerChanges.ICON_FIELD);
		return items.get(0).get(InvokerChanges.ICON_FIELD);
	}

	/** The value of the field {@code icon} of the read of the invoker: the fingerprint, or {@code null}. */
	private Object readIconOf(LoggedInUser user, String key) {
		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);
		assertThat(read).as("the read of the invoker").hasStatusOk();
		Map<String, Object> fields = JsonPath.read(LoginRequests.bodyOf(read), "$");
		assertThat(fields).as("the fields of the read").containsKey(InvokerChanges.ICON_FIELD);
		return fields.get(InvokerChanges.ICON_FIELD);
	}

	/** The number of icon documents of the invoker in the database, read without the tenant limit. */
	private long storedIconsOf(String key) {
		return mongo.getCollection(ICONS).countDocuments(new Document("_id", ICON_ID_PREFIX + key));
	}

	/** Removes the invoker from the database, so that its invoker key is a key that no invoker has. */
	private void removeInvoker(String key) {
		long removed = mongo.getCollection(INVOKER_COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
	}

	/** The response is the error of an unknown invoker key, with the media type and the body of the second one. */
	private static void assertSameResponse(String description, MvcTestResult actual, MvcTestResult ofAnUnknownKey) {
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, "icon-not-found");
		assertThat(actual).as(description).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(actual.getResponse().getContentType()).as("the media type of %s", description)
			.isEqualTo(ofAnUnknownKey.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(actual)).as("the body of %s", description)
			.isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	/** The XML file of the download of the invoker. */
	private byte[] downloadOf(LoggedInUser user, String key) {
		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), key);
		assertThat(download).as("the download of the invoker").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_XML);
		return download.getResponse().getContentAsByteArray();
	}

	/**
	 * Asserts that the log holds no start of the image: not in base64, not in base64url, not in hexadecimal and not as
	 * the numbers of its bytes.
	 */
	private static void assertNoPartInTheLog(String log, String description, byte[] image) {
		byte[] start = Arrays.copyOf(image, LOGGED_BYTES);
		assertThat(log).as("the log, for %s", description)
			.doesNotContain(Base64.getEncoder().encodeToString(start))
			.doesNotContain(Base64.getUrlEncoder().encodeToString(start))
			.doesNotContainIgnoringCase(HexFormat.of().formatHex(start))
			.doesNotContain(decimalNumbers(start));
	}

	/** The bytes as decimal numbers with a comma and a space between them, the text form of a Java byte array. */
	private static String decimalNumbers(byte[] bytes) {
		StringBuilder numbers = new StringBuilder();
		for (int i = 0; i < bytes.length; i++) {
			numbers.append(i == 0 ? "" : ", ").append(bytes[i]);
		}
		return numbers.toString();
	}

	/**
	 * Runs the action with the log of the web layer at the level TRACE and the logs of the data access of Spring and of
	 * core at the level DEBUG, as an operator can set them, and sets the levels of before again after the action.
	 */
	private static <T> T withTheLogsAtTraceAndDebug(Supplier<T> action) {
		Map<String, LogLevel> levels = new LinkedHashMap<>();
		levels.put(WEB_LOGGER, LogLevel.TRACE);
		DEBUG_LOGGERS.forEach(logger -> levels.put(logger, LogLevel.DEBUG));
		LoggingSystem logging = LoggingSystem.get(InvokerIconIntegrationTest.class.getClassLoader());
		Map<String, LogLevel> configured = new LinkedHashMap<>();
		levels.keySet()
			.forEach(logger -> configured.put(logger, logging.getLoggerConfiguration(logger).getConfiguredLevel()));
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

	/**
	 * A GIF file of 200 × 100 pixels with zero bytes after its end, to 6 MB: the body is above the size limit, and its
	 * content is no PNG and no JPEG.
	 */
	private static byte[] gifOf6Mb() {
		return Arrays.copyOf(ImageFiles.gif(200, 100), SIX_MEGABYTES);
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** Gives the OpenCelium user the access level on the invoker of the owner. */
	private void share(LoggedInUser owner, String key, LoggedInUser user, String level) {
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share with the level %s", level)
			.hasStatusOk();
	}

	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/**
	 * The icon that an OpenCelium user set.
	 *
	 * @param fingerprint the fingerprint of the response of the set
	 * @param png         the PNG of a read after the set
	 */
	private record Icon(String fingerprint, byte[] png) {

	}

}
