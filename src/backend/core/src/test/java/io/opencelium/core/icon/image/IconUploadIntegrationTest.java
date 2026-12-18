package io.opencelium.core.icon.image;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import com.mongodb.client.result.UpdateResult;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.assertion.ImageAssertions;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.ImageFiles.Quadrant;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.IconRequests.ME;
import static io.opencelium.core.testsupport.IconRequests.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * The icon of an OpenCelium user at {@code /api/icons/users/{id}}, where the ID is the user ID or {@code me}.
 * <p>
 * {@code PUT} with a PNG or a JPEG body keeps a clean PNG that fits in 256 × 256 pixels and answers with its
 * fingerprint in the field {@code icon}. {@code GET} gives that PNG with the media type {@code image/png} and the
 * fingerprint as a strong {@code ETag}, and 404 {@code icon-not-found} without an icon. {@code DELETE} answers 204, also
 * without an icon. An unknown kind gets 404 {@code icon-not-found}.
 * <p>
 * A JPEG photo with an EXIF orientation shows upright in the kept PNG, and the PNG holds no EXIF data and no GPS
 * position of the photo.
 * <p>
 * A refused upload keeps nothing, and an old icon stays with its PNG and its fingerprint: a GIF, an SVG, a WebP, a
 * damaged file, a JPEG with CMYK colours, a JPEG with more than 30 scans, a media type other than PNG and JPEG, and a
 * request without the header {@code Content-Type} get 415 {@code unsupported-icon}; the content decides, so a JPEG
 * with the media type of a PNG is valid. A body above 5 MB (5,242,880 bytes), with the header {@code Content-Length}
 * or in chunks without it, and an image whose header declares more than 4096 pixels in width or height get 413
 * {@code icon-too-large}. A body of exactly 5 MB is valid.
 * <p>
 * Core decodes at most 2 uploads at the same time, and an upload waits at most 5 seconds for a free place: an upload
 * that gets no place in that time gets 503 {@code icons-busy}, and the old icon stays. The clean copy of the
 * application has the 2 places and the wait of 5 seconds of the application, on places that the test can take.
 * <p>
 * Each OpenCelium user of the tenant reads the icon of another by its user ID. Only the OpenCelium user itself sets
 * and removes its icon: another OpenCelium user, also the tenant admin, gets 403 {@code access-denied}, and the icon
 * stays. A user ID that no OpenCelium user of the tenant has gets 404 {@code icon-not-found}, also the user ID of an
 * OpenCelium user of another tenant.
 * <p>
 * The application runs on a random port, so that a body goes in chunks without a length; each other request goes
 * through MockMvc. Each test logs in its own new OpenCelium users with the role {@code MEMBER}.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class IconUploadIntegrationTest {

	/** The largest body of an upload: 5 MB. */
	private static final int MAX_BODY_BYTES = 5_242_880;

	private static final String ICONS = "icons";

	private static final String OTHER_TENANT = "tenant-a";

	private static final String PNG = MediaType.IMAGE_PNG_VALUE;

	private static final String JPEG = MediaType.IMAGE_JPEG_VALUE;

	/** The form of a fingerprint: 22 characters of base64url, without padding. */
	private static final String FINGERPRINT_FORM = "[A-Za-z0-9_-]{22}";

	private static final Duration TIMEOUT = Duration.ofSeconds(30);

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	/** The number of uploads that core decodes at the same time. */
	private static final int PARALLEL_DECODES = 2;

	/** The longest wait of an upload for a free decode place. */
	private static final Duration DECODE_WAIT = Duration.ofSeconds(5);

	/** The longest time of a busy upload besides its wait: the login check, the access check and the answer. */
	private static final Duration REQUEST_TOLERANCE = Duration.ofSeconds(2);

	/** The decode places of the clean copy of the application, which the test can take. */
	private static final Semaphore DECODE_PLACES = new Semaphore(IconImages.MAX_PARALLEL_DECODES);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, IconUploadIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	IconImages images;

	/** The clean copy of the application, with its limits, on the decode places of the test. */
	static IconImages images() {
		return new IconImages(DECODE_PLACES, IconImages.MAX_DECODE_WAIT);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	// The set, the read and the removal of the own icon.

	@Test
	void putGivesTheFingerprintAndGetGivesA256By128PngWhenTheUserUploadsA2000By1000Png() {
		LoggedInUser anna = logInANewUser();

		MvcTestResult put = IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME, ImageFiles.png(2000, 1000));

		assertThat(put).hasStatusOk();
		String fingerprint = IconRequests.fingerprintOf(put);
		assertThat(fingerprint).as("the fingerprint").matches(FINGERPRINT_FORM);
		assertIcon(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), fingerprint, 256, 128);
	}

	@Test
	void putSetsTheIconWhenThePathNamesTheUserIdOfTheSender() {
		LoggedInUser anna = logInANewUser();

		MvcTestResult put = IconRequests.putPng(mvc, anna.sessionJwt(), USERS, anna.userId(),
				ImageFiles.png(2000, 1000));

		assertThat(put).hasStatusOk();
		String fingerprint = IconRequests.fingerprintOf(put);
		assertIcon(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), fingerprint, 256, 128);
		assertIcon(IconRequests.get(mvc, anna.sessionJwt(), USERS, anna.userId()), fingerprint, 256, 128);
	}

	@Test
	void putReplacesTheIconWhenTheUserHasAnIcon() {
		LoggedInUser anna = logInANewUser();
		Icon old = setAnIcon(anna);

		MvcTestResult put = IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME, ImageFiles.png(100, 50));

		assertThat(put).hasStatusOk();
		String fingerprint = IconRequests.fingerprintOf(put);
		assertThat(fingerprint).as("the fingerprint of the new icon").isNotEqualTo(old.fingerprint());
		assertIcon(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), fingerprint, 100, 50);
	}

	@Test
	void getGivesIconNotFoundWhenTheUserHasNoIcon() {
		LoggedInUser anna = logInANewUser();

		LoginRequests.assertProblem(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), HttpStatus.NOT_FOUND,
				"icon-not-found");
	}

	@Test
	void deleteGivesNoContentAndGetGivesIconNotFoundWhenTheUserHasAnIcon() {
		LoggedInUser anna = logInANewUser();
		setAnIcon(anna);

		MvcTestResult delete = IconRequests.delete(mvc, anna.sessionJwt(), USERS, ME);

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		LoginRequests.assertProblem(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), HttpStatus.NOT_FOUND,
				"icon-not-found");
	}

	@Test
	void deleteGivesNoContentWhenTheUserHasNoIcon() {
		LoggedInUser anna = logInANewUser();

		assertThat(IconRequests.delete(mvc, anna.sessionJwt(), USERS, ME)).hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void requestGivesIconNotFoundWhenTheKindIsUnknown() {
		LoggedInUser anna = logInANewUser();
		String kind = "workflows";

		LoginRequests.assertProblem(IconRequests.get(mvc, anna.sessionJwt(), kind, "x"), HttpStatus.NOT_FOUND,
				"icon-not-found");
		LoginRequests.assertProblem(IconRequests.putPng(mvc, anna.sessionJwt(), kind, "x", ImageFiles.png(100, 50)),
				HttpStatus.NOT_FOUND, "icon-not-found");
		LoginRequests.assertProblem(IconRequests.delete(mvc, anna.sessionJwt(), kind, "x"), HttpStatus.NOT_FOUND,
				"icon-not-found");
	}

	// The clean copy of a photo.

	/**
	 * A phone photo with the EXIF orientation 6 and a GPS position: the kept PNG shows the photo upright, so its width
	 * and its height swap, and it holds no EXIF data and no GPS position. The photo has 4 quadrants in 4 colours, so the
	 * test sees where each stored quadrant shows.
	 */
	@Test
	void putKeepsAnUprightPngWithoutExifDataWhenTheJpegHasTheOrientation6AndAGpsPosition() {
		LoggedInUser anna = logInANewUser();
		byte[] photo = ImageFiles.photo(2000, 1000, 6);
		byte[] exifText = ImageFiles.METADATA_TEXT.getBytes(StandardCharsets.US_ASCII);
		assertThat(Bytes.contains(photo, exifText)).as("the EXIF data in the upload").isTrue();

		MvcTestResult put = IconRequests.put(mvc, anna.sessionJwt(), USERS, ME, JPEG, photo);

		assertThat(put).hasStatusOk();
		MvcTestResult get = IconRequests.get(mvc, anna.sessionJwt(), USERS, ME);
		assertIcon(get, IconRequests.fingerprintOf(put), 128, 256);
		byte[] png = get.getResponse().getContentAsByteArray();
		ImageAssertions.assertQuadrants(ImageFiles.read(png), Quadrant.BOTTOM_LEFT, Quadrant.TOP_LEFT,
				Quadrant.BOTTOM_RIGHT, Quadrant.TOP_RIGHT);
		assertThat(ImageFiles.chunkTypesOf(png)).as("the chunk types of the PNG")
			.doesNotContainAnyElementsOf(ImageFiles.METADATA_CHUNK_TYPES);
		assertThat(Bytes.contains(png, exifText)).as("the EXIF data in the PNG").isFalse();
	}

	// The content and the media type of an upload.

	/**
	 * @param description the content and the media type of the case
	 * @param body        a file that is no PNG and no JPEG, a damaged file, or a JPEG with CMYK colours
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("unsupportedUploads")
	void putGivesUnsupportedIconAndKeepsTheOldIconWhenTheContentIsNoPngAndNoJpeg(String description, byte[] body,
			String mediaType) {
		LoggedInUser anna = logInANewUser();
		Icon old = setAnIcon(anna);

		MvcTestResult put = IconRequests.put(mvc, anna.sessionJwt(), USERS, ME, mediaType, body);

		LoginRequests.assertProblem(put, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-icon");
		assertTheIconStays(anna, old);
	}

	/** A GIF, an SVG and a WebP file with the media type of a PNG: core examines the content, not only the header. */
	static Stream<Arguments> unsupportedUploads() {
		return Stream.of(arguments("a GIF as image/png", ImageFiles.gif(200, 100), PNG),
				arguments("an SVG as image/png", ImageFiles.svg(200, 100), PNG),
				arguments("a WebP as image/png", ImageFiles.webp(), PNG),
				arguments("a damaged PNG", ImageFiles.damagedPng(), PNG),
				arguments("a damaged JPEG", ImageFiles.damagedJpeg(), JPEG),
				arguments("a CMYK JPEG", ImageFiles.cmykJpeg(), JPEG),
				arguments("a JPEG with 31 scans", ImageFiles.jpegWithScans(64, 64, 31), JPEG));
	}

	@Test
	void putGivesUnsupportedIconAndKeepsNoIconWhenTheUserHasNoIcon() {
		LoggedInUser anna = logInANewUser();

		MvcTestResult put = IconRequests.put(mvc, anna.sessionJwt(), USERS, ME, PNG, ImageFiles.gif(200, 100));

		LoginRequests.assertProblem(put, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-icon");
		LoginRequests.assertProblem(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), HttpStatus.NOT_FOUND,
				"icon-not-found");
	}

	@Test
	void putGivesTheIconWhenTheJpegHasTheMediaTypeOfAPng() {
		LoggedInUser anna = logInANewUser();

		MvcTestResult put = IconRequests.put(mvc, anna.sessionJwt(), USERS, ME, PNG, ImageFiles.jpeg(2000, 1000));

		assertThat(put).hasStatusOk();
		assertIcon(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), IconRequests.fingerprintOf(put), 256, 128);
	}

	@ParameterizedTest
	@ValueSource(strings = { "application/octet-stream", "image/gif" })
	void putGivesUnsupportedIconAndKeepsTheOldIconWhenTheMediaTypeIsNotPngOrJpeg(String mediaType) {
		LoggedInUser anna = logInANewUser();
		Icon old = setAnIcon(anna);

		MvcTestResult put = IconRequests.put(mvc, anna.sessionJwt(), USERS, ME, mediaType, ImageFiles.png(100, 50));

		LoginRequests.assertProblem(put, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-icon");
		assertTheIconStays(anna, old);
	}

	@Test
	void putGivesUnsupportedIconAndKeepsTheOldIconWhenTheRequestHasNoMediaType() {
		LoggedInUser anna = logInANewUser();
		Icon old = setAnIcon(anna);

		MvcTestResult put = IconRequests.putWithoutMediaType(mvc, anna.sessionJwt(), USERS, ME,
				ImageFiles.png(100, 50));

		assertThat(put.getRequest().getContentType()).as("the media type of the request").isNull();
		LoginRequests.assertProblem(put, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-icon");
		assertTheIconStays(anna, old);
	}

	// The size of an upload.

	@Test
	void putGivesTheIconWhenTheBodyHasExactly5Mb() {
		LoggedInUser anna = logInANewUser();

		MvcTestResult put = IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME,
				ImageFiles.pngOfFileSize(2000, 1000, MAX_BODY_BYTES));

		assertThat(put).hasStatusOk();
		assertIcon(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), IconRequests.fingerprintOf(put), 256, 128);
	}

	@Test
	void putGivesIconTooLargeAndKeepsTheOldIconWhenTheBodyWithAContentLengthHasOneByteMoreThan5Mb() {
		LoggedInUser anna = logInANewUser();
		Icon old = setAnIcon(anna);

		MvcTestResult put = IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME,
				ImageFiles.pngOfFileSize(2000, 1000, MAX_BODY_BYTES + 1));

		LoginRequests.assertProblem(put, HttpStatus.CONTENT_TOO_LARGE, "icon-too-large");
		assertTheIconStays(anna, old);
	}

	@Test
	void putGivesIconTooLargeAndKeepsTheOldIconWhenTheBodyInChunksHasOneByteMoreThan5Mb() {
		LoggedInUser anna = logInANewUser();
		Icon old = setAnIcon(anna);

		HttpResponse<String> put = putInChunks(anna, ImageFiles.pngOfFileSize(2000, 1000, MAX_BODY_BYTES + 1));

		assertThat(put.statusCode()).as("the status code").isEqualTo(HttpStatus.CONTENT_TOO_LARGE.value());
		assertThat(put.headers().firstValue(HttpHeaders.CONTENT_TYPE)).as("the media type")
			.hasValueSatisfying(type -> assertThat(MediaType.parseMediaType(type))
				.matches(MediaType.APPLICATION_PROBLEM_JSON::isCompatibleWith));
		assertThat(JsonPath.<String>read(put.body(), "$.code")).as("the error code").isEqualTo("icon-too-large");
		assertTheIconStays(anna, old);
	}

	@Test
	void putGivesIconTooLargeAndKeepsNoIconWhenTheUserHasNoIcon() {
		LoggedInUser anna = logInANewUser();

		MvcTestResult put = IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME,
				ImageFiles.pngOfFileSize(2000, 1000, MAX_BODY_BYTES + 1));

		LoginRequests.assertProblem(put, HttpStatus.CONTENT_TOO_LARGE, "icon-too-large");
		LoginRequests.assertProblem(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME), HttpStatus.NOT_FOUND,
				"icon-not-found");
	}

	/** The header declares the size, and the file has no pixel data. */
	@ParameterizedTest(name = "a header of {0} × {1}")
	@CsvSource({ "5000, 5000", "4097, 1", "1, 4097" })
	void putGivesIconTooLargeAndKeepsTheOldIconWhenTheHeaderDeclaresMoreThan4096Pixels(int width, int height) {
		LoggedInUser anna = logInANewUser();
		Icon old = setAnIcon(anna);

		MvcTestResult put = IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME, ImageFiles.pngHeader(width, height));

		LoginRequests.assertProblem(put, HttpStatus.CONTENT_TOO_LARGE, "icon-too-large");
		assertTheIconStays(anna, old);
	}

	// The decodes at the same time.

	/**
	 * The test takes the 2 decode places of the application, so the upload gets no place: it waits 5 seconds, and then
	 * it gets 503. The test gives the places back after the response.
	 */
	@Test
	void putGivesIconsBusyAfter5SecondsAndKeepsTheOldIconWhenEachDecodePlaceStaysTaken() {
		LoggedInUser anna = logInANewUser();
		Icon old = setAnIcon(anna);
		assertThat(DECODE_PLACES.tryAcquire(PARALLEL_DECODES)).as("the %d decode places of the application",
				PARALLEL_DECODES).isTrue();
		MvcTestResult put;
		Duration time;
		try {
			long start = System.nanoTime();
			put = IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME, ImageFiles.png(100, 50));
			time = Duration.ofNanos(System.nanoTime() - start);
		}
		finally {
			DECODE_PLACES.release(PARALLEL_DECODES);
		}

		LoginRequests.assertProblem(put, HttpStatus.SERVICE_UNAVAILABLE, "icons-busy");
		assertThat(time).as("the time of the upload").isBetween(DECODE_WAIT, DECODE_WAIT.plus(REQUEST_TOLERANCE));
		assertTheIconStays(anna, old);
	}

	// The icon of another OpenCelium user.

	@Test
	void getGivesTheIconOfAnotherUserWhenThePathNamesItsUserId() {
		LoggedInUser anna = logInANewUser();
		LoggedInUser ben = logInANewUser();
		Icon icon = setAnIcon(anna);

		MvcTestResult get = IconRequests.get(mvc, ben.sessionJwt(), USERS, anna.userId());

		assertIcon(get, icon.fingerprint(), 256, 128);
		assertThat(get.getResponse().getContentAsByteArray()).as("the PNG of the icon").isEqualTo(icon.png());
	}

	@Test
	void putGivesAccessDeniedAndKeepsTheIconWhenThePathNamesAnotherUser() {
		LoggedInUser anna = logInANewUser();
		LoggedInUser ben = logInANewUser();
		Icon icon = setAnIcon(anna);

		MvcTestResult put = IconRequests.putPng(mvc, ben.sessionJwt(), USERS, anna.userId(), ImageFiles.png(100, 50));

		LoginRequests.assertProblem(put, HttpStatus.FORBIDDEN, "access-denied");
		assertTheIconStays(anna, icon);
	}

	@Test
	void deleteGivesAccessDeniedAndKeepsTheIconWhenThePathNamesAnotherUser() {
		LoggedInUser anna = logInANewUser();
		LoggedInUser ben = logInANewUser();
		Icon icon = setAnIcon(anna);

		MvcTestResult delete = IconRequests.delete(mvc, ben.sessionJwt(), USERS, anna.userId());

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, "access-denied");
		assertTheIconStays(anna, icon);
	}

	/** The default admin of the setup has the role {@code ADMIN}, so it is the tenant admin of the self-host mode. */
	@Test
	void putAndDeleteGiveAccessDeniedAndKeepTheIconWhenTheTenantAdminNamesAnotherUser() {
		LoggedInUser anna = logInANewUser();
		Icon icon = setAnIcon(anna);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult put = IconRequests.putPng(mvc, admin, USERS, anna.userId(), ImageFiles.png(100, 50));
		MvcTestResult delete = IconRequests.delete(mvc, admin, USERS, anna.userId());

		LoginRequests.assertProblem(put, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, "access-denied");
		assertTheIconStays(anna, icon);
	}

	@Test
	void requestGivesIconNotFoundWhenNoUserOfTheTenantHasTheUserId() {
		LoggedInUser anna = logInANewUser();
		String unknown = new ObjectId().toHexString();

		LoginRequests.assertProblem(IconRequests.get(mvc, anna.sessionJwt(), USERS, unknown), HttpStatus.NOT_FOUND,
				"icon-not-found");
		LoginRequests.assertProblem(IconRequests.putPng(mvc, anna.sessionJwt(), USERS, unknown,
				ImageFiles.png(100, 50)), HttpStatus.NOT_FOUND, "icon-not-found");
		LoginRequests.assertProblem(IconRequests.delete(mvc, anna.sessionJwt(), USERS, unknown),
				HttpStatus.NOT_FOUND, "icon-not-found");
	}

	/**
	 * In the self-host mode no request runs for another tenant, so the test moves the OpenCelium user with the icon to
	 * another tenant of the same database: the OpenCelium user of the self-host tenant then asks for the icon of an
	 * OpenCelium user of another tenant, as an OpenCelium user of another tenant asks for an icon of this tenant.
	 */
	@Test
	void getGivesIconNotFoundWhenTheUserWithTheIconIsOfAnotherTenant() {
		LoggedInUser anna = logInANewUser();
		LoggedInUser ben = logInANewUser();
		setAnIcon(anna);
		assertThat(IconRequests.get(mvc, ben.sessionJwt(), USERS, anna.userId())).as("the read in the same tenant")
			.hasStatusOk();

		moveToAnotherTenant(anna);

		LoginRequests.assertProblem(IconRequests.get(mvc, ben.sessionJwt(), USERS, anna.userId()),
				HttpStatus.NOT_FOUND, "icon-not-found");
	}

	/** The read gives a PNG of the size, with the media type of a PNG and the fingerprint as a strong ETag. */
	private static void assertIcon(MvcTestResult get, String fingerprint, int width, int height) {
		assertThat(get).hasStatusOk().hasContentType(MediaType.IMAGE_PNG);
		assertThat(get).headers().hasValue(HttpHeaders.ETAG, "\"" + fingerprint + "\"");
		byte[] png = get.getResponse().getContentAsByteArray();
		assertThat(ImageFiles.isPng(png)).as("the signature of a PNG file").isTrue();
		BufferedImage image = ImageFiles.read(png);
		assertThat(image.getWidth()).as("the width").isEqualTo(width);
		assertThat(image.getHeight()).as("the height").isEqualTo(height);
	}

	/** The read of the OpenCelium user gives the PNG and the fingerprint of the icon. */
	private void assertTheIconStays(LoggedInUser user, Icon icon) {
		MvcTestResult get = IconRequests.get(mvc, user.sessionJwt(), USERS, ME);
		assertThat(get).as("the read of the icon").hasStatusOk();
		assertThat(get).headers().hasValue(HttpHeaders.ETAG, "\"" + icon.fingerprint() + "\"");
		assertThat(get.getResponse().getContentAsByteArray()).as("the PNG of the icon").isEqualTo(icon.png());
	}

	/** Sets a 2000 × 1000 PNG as the icon of the OpenCelium user, and reads the kept PNG. */
	private Icon setAnIcon(LoggedInUser user) {
		String fingerprint = IconRequests.setMyIcon(mvc, user.sessionJwt(), ImageFiles.png(2000, 1000));
		MvcTestResult get = IconRequests.get(mvc, user.sessionJwt(), USERS, ME);
		assertThat(get).as("the read of the new icon").hasStatusOk();
		return new Icon(fingerprint, get.getResponse().getContentAsByteArray());
	}

	/**
	 * Moves the OpenCelium user, and each icon of the self-host tenant, to another tenant of the same database, with
	 * the plain template: the tenant-document access never moves a document to another tenant.
	 */
	private void moveToAnotherTenant(LoggedInUser user) {
		UpdateResult users = mongo.updateFirst(query(where("_id").is(user.userId())),
				Update.update(TenantDocument.TENANT_ID, OTHER_TENANT), UserDocument.class);
		assertThat(users.getModifiedCount()).as("the moved OpenCelium user").isEqualTo(1);
		UpdateResult icons = mongo.updateMulti(query(where(TenantDocument.TENANT_ID).is(TenantId.SELF_HOST.value())),
				Update.update(TenantDocument.TENANT_ID, OTHER_TENANT), ICONS);
		assertThat(icons.getModifiedCount()).as("the moved icons of the collection %s", ICONS).isPositive();
	}

	/** A set of the own icon with a PNG body in chunks, without the header {@code Content-Length}, through HTTP. */
	private HttpResponse<String> putInChunks(LoggedInUser user, byte[] body) {
		HttpRequest request = HttpRequest
			.newBuilder(URI.create("http://localhost:" + port + IconRequests.path(USERS, ME)))
			.timeout(TIMEOUT)
			.header(HttpHeaders.CONTENT_TYPE, PNG)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.sessionJwt())
			.PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
			.build();
		try {
			return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
		}
		catch (IOException ex) {
			throw new AssertionError("the request in chunks failed", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError("the request in chunks was interrupted", ex);
		}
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
