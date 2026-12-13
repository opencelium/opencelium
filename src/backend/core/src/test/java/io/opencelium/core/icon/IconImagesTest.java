package io.opencelium.core.icon;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.fixture.ImageFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The clean copy of an uploaded image is a new PNG that fits in 256 × 256 pixels with the aspect ratio of the upload:
 * a 2000 × 1000 image gives 256 × 128, and a smaller image keeps its size. The upload is a PNG or a JPEG file with the
 * media type {@code image/png} or {@code image/jpeg}, and the content gives the format: a JPEG with the media type of
 * a PNG is valid. The type and the subtype of the media type have no case, and its parameters do not apply. No media
 * type, another media type, and a GIF, an SVG or a WebP file, a damaged file and a JPEG with CMYK colours are not
 * supported, whatever the media type. A file that the decoder refuses with an exception is damaged; a JPEG that ends
 * inside its scan data, as after a broken transfer, is not, and gives a PNG. A JPEG with restart markers gives a PNG.
 * A JPEG with a reserved marker code is not supported, although the decoder reads past it. A JPEG with more than 30
 * scans is not supported, also when the scans hide behind a marker code that the decoder skips, and a JPEG with 30
 * scans gives a PNG. An image whose header declares more than 4096 pixels in width or height is too large, also when
 * the frame header that the decoder reads hides behind another one; the header of such a test file has no pixel data
 * of that size, so the result of a decode would not be "too large".
 * <p>
 * The clean copy holds the fingerprint of its PNG: 22 characters of base64url. 2 equal uploads give the same
 * fingerprint, 2 different uploads that give the same kept PNG give the same fingerprint, and a different image gives
 * a different fingerprint.
 */
class IconImagesTest {

	private static final String PNG = "image/png";

	private static final String JPEG = "image/jpeg";

	/** The form of a fingerprint: 22 characters of base64url, without padding. */
	private static final String FINGERPRINT_FORM = "[A-Za-z0-9_-]{22}";

	private final IconImages images = new IconImages();

	/**
	 * @param description the case of the table
	 * @param upload      an image larger than 256 pixels in width or height
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("largerImages")
	void cleanCopyGivesAPngThatFitsIn256PixelsWithTheAspectRatioWhenTheImageIsLarger(String description,
			byte[] upload, String mediaType, int width, int height) {
		assertPng(images.cleanCopy(upload, mediaType), width, height);
	}

	/** A landscape and a portrait image, each as a PNG and as a JPEG, and an image of the largest size, 4096 pixels. */
	static Stream<Arguments> largerImages() {
		return Stream.of(arguments("a 2000 × 1000 PNG", ImageFiles.png(2000, 1000), PNG, 256, 128),
				arguments("a 2000 × 1000 JPEG", ImageFiles.jpeg(2000, 1000), JPEG, 256, 128),
				arguments("a 1000 × 2000 PNG", ImageFiles.png(1000, 2000), PNG, 128, 256),
				arguments("a 1000 × 2000 JPEG", ImageFiles.jpeg(1000, 2000), JPEG, 128, 256),
				arguments("a 4096 × 64 PNG", ImageFiles.png(4096, 64), PNG, 256, 4),
				arguments("a 64 × 4096 PNG", ImageFiles.png(64, 4096), PNG, 4, 256));
	}

	/**
	 * @param description the case of the table
	 * @param upload      an image that fits in 256 × 256 pixels
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("smallerImages")
	void cleanCopyGivesAPngOfTheSameSizeWhenTheImageFitsIn256Pixels(String description, byte[] upload,
			String mediaType, int width, int height) {
		assertPng(images.cleanCopy(upload, mediaType), width, height);
	}

	static Stream<Arguments> smallerImages() {
		return Stream.of(arguments("a 100 × 50 PNG", ImageFiles.png(100, 50), PNG, 100, 50),
				arguments("a 100 × 50 JPEG", ImageFiles.jpeg(100, 50), JPEG, 100, 50),
				arguments("a 256 × 256 PNG", ImageFiles.png(256, 256), PNG, 256, 256));
	}

	@Test
	void cleanCopyGivesAPngWhenTheJpegHasTheMediaTypeOfAPng() {
		assertPng(images.cleanCopy(ImageFiles.jpeg(2000, 1000), PNG), 256, 128);
	}

	@Test
	void cleanCopyGivesAPngWhenThePngHasTheMediaTypeOfAJpeg() {
		assertPng(images.cleanCopy(ImageFiles.png(100, 50), JPEG), 100, 50);
	}

	/**
	 * @param description the content and the media type of the case
	 * @param upload      a file that is no PNG and no JPEG, a damaged file, or a JPEG with CMYK colours
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("unsupportedContents")
	void cleanCopyGivesNotSupportedWhenTheContentIsNoPngAndNoJpegThatCoreReads(String description, byte[] upload,
			String mediaType) {
		assertThat(images.cleanCopy(upload, mediaType)).isInstanceOf(CleanCopy.NotSupported.class);
	}

	/** Each content with each of the 2 media types of an upload: the content decides, not the media type. */
	static Stream<Arguments> unsupportedContents() {
		List<Arguments> cases = new ArrayList<>();
		for (String mediaType : List.of(PNG, JPEG)) {
			cases.add(arguments("a GIF as " + mediaType, ImageFiles.gif(200, 100), mediaType));
			cases.add(arguments("an SVG as " + mediaType, ImageFiles.svg(200, 100), mediaType));
			cases.add(arguments("a WebP as " + mediaType, ImageFiles.webp(), mediaType));
			cases.add(arguments("a damaged PNG as " + mediaType, ImageFiles.damagedPng(), mediaType));
			cases.add(arguments("a damaged JPEG as " + mediaType, ImageFiles.damagedJpeg(), mediaType));
			cases.add(arguments("a CMYK JPEG as " + mediaType, ImageFiles.cmykJpeg(), mediaType));
		}
		return cases.stream();
	}

	/**
	 * A broken transfer is no damaged image: the decoder reads such a file with a warning and throws no exception, so
	 * core keeps a PNG of it.
	 */
	@Test
	void cleanCopyGivesAPngWhenTheJpegEndsInsideItsScanData() {
		assertPng(images.cleanCopy(ImageFiles.jpegCutInScanData(2000, 1000), JPEG), 256, 128);
	}

	@ParameterizedTest
	@ValueSource(strings = { "application/octet-stream", "image/gif", "image/webp", "image/svg+xml" })
	void cleanCopyGivesNotSupportedWhenTheMediaTypeIsNotPngOrJpeg(String mediaType) {
		assertThat(images.cleanCopy(ImageFiles.png(100, 50), mediaType)).isInstanceOf(CleanCopy.NotSupported.class);
	}

	/**
	 * @param description the case of the table
	 * @param upload      a file whose header declares more than 4096 pixels in width or height, without the pixel data
	 *                    of that size
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("tooLargeHeaders")
	void cleanCopyGivesTooLargeWithoutADecodeWhenTheHeaderDeclaresMoreThan4096Pixels(String description,
			byte[] upload, String mediaType) {
		assertThat(images.cleanCopy(upload, mediaType)).isInstanceOf(CleanCopy.TooLarge.class);
	}

	static Stream<Arguments> tooLargeHeaders() {
		return Stream.of(arguments("a PNG header of 5000 × 5000", ImageFiles.pngHeader(5000, 5000), PNG),
				arguments("a PNG header of 4097 × 1", ImageFiles.pngHeader(4097, 1), PNG),
				arguments("a PNG header of 1 × 4097", ImageFiles.pngHeader(1, 4097), PNG),
				arguments("a JPEG header of 5000 × 5000", ImageFiles.jpegHeader(5000, 5000), JPEG));
	}

	/**
	 * The size that counts is the size that the decoder reads: a walk over the segments by their lengths finds a frame
	 * header of 100 × 100 pixels, and the decoder finds a hidden frame header of 5000 × 5000 pixels. The file has no
	 * pixel data of that size, so a decode of it would give a PNG and not the refusal.
	 */
	@Test
	void cleanCopyGivesTooLargeWithoutADecodeWhenAHiddenFrameHeaderDeclaresMoreThan4096Pixels() {
		byte[] upload = ImageFiles.jpegWithHiddenFrameHeader(5000, 5000);

		assertThat(images.cleanCopy(upload, JPEG)).isInstanceOf(CleanCopy.TooLarge.class);
	}

	/** Each scan of a progressive JPEG is 1 more pass of the decoder over the image. */
	@Test
	void cleanCopyGivesNotSupportedWhenTheJpegHasMoreThan30Scans() {
		byte[] upload = ImageFiles.jpegWithScans(64, 64, 31);

		assertThat(images.cleanCopy(upload, JPEG)).isInstanceOf(CleanCopy.NotSupported.class);
	}

	@Test
	void cleanCopyGivesAPngWhenTheJpegHas30Scans() {
		byte[] upload = ImageFiles.jpegWithScans(64, 64, 30);

		assertPng(images.cleanCopy(upload, JPEG), 64, 64);
	}

	/**
	 * The scans that count are the scans that the decoder runs: a walk over the segments by their lengths jumps over
	 * the reserved marker code {@code 05} and finds 11 scans, and the decoder discards the code in the scan data of a
	 * scan with a restart interval and runs the 31 scans behind it.
	 */
	@Test
	void cleanCopyGivesNotSupportedWhenScansHideBehindAMarkerThatTheDecoderSkips() {
		byte[] upload = ImageFiles.jpegWithScansBehindAReservedMarker(64, 64, 31);

		assertThat(images.cleanCopy(upload, JPEG)).isInstanceOf(CleanCopy.NotSupported.class);
	}

	/** A reserved marker code has no use in a JPEG file, and the decoder of the JDK reads past it with a warning. */
	@Test
	void cleanCopyGivesNotSupportedWhenTheJpegHasAReservedMarkerCode() {
		byte[] upload = ImageFiles.jpegWithReservedMarker(64, 64);

		assertThat(images.cleanCopy(upload, JPEG)).isInstanceOf(CleanCopy.NotSupported.class);
	}

	/** Restart markers in the scan data are part of a valid JPEG file. */
	@Test
	void cleanCopyGivesAPngWhenTheJpegHasRestartMarkers() {
		byte[] upload = ImageFiles.jpegWithRestartMarkers(64, 64);

		assertPng(images.cleanCopy(upload, JPEG), 64, 64);
	}

	@Test
	void cleanCopyGivesNotSupportedWhenTheRequestHasNoMediaType() {
		assertThat(images.cleanCopy(ImageFiles.png(100, 50), null)).isInstanceOf(CleanCopy.NotSupported.class);
	}

	/** The type and the subtype of a media type have no case, and the parameters of a media type do not apply. */
	@ParameterizedTest
	@ValueSource(strings = { "IMAGE/PNG", "image/png; charset=UTF-8" })
	void cleanCopyGivesAPngWhenTheMediaTypeIsAPngInAnotherCaseOrWithAParameter(String mediaType) {
		assertPng(images.cleanCopy(ImageFiles.png(100, 50), mediaType), 100, 50);
	}

	@Test
	void cleanCopyGivesTheSameFingerprintWhenTheUploadsAreEqual() {
		byte[] upload = ImageFiles.png(100, 50);
		byte[] equalUpload = upload.clone();

		String fingerprint = fingerprintOf(images.cleanCopy(upload, PNG));
		String fingerprintOfTheEqualUpload = fingerprintOf(images.cleanCopy(equalUpload, PNG));

		assertThat(fingerprintOfTheEqualUpload).isEqualTo(fingerprint);
	}

	/**
	 * The fingerprint comes from the kept PNG, not from the upload: the second upload has the same pixels and a chunk
	 * that no reader knows, which the clean copy does not keep.
	 */
	@Test
	void cleanCopyGivesTheSameFingerprintWhenTwoUploadsGiveTheSameKeptPng() {
		byte[] upload = ImageFiles.png(100, 50);
		byte[] uploadWithMoreData = ImageFiles.pngOfFileSize(100, 50, upload.length + 1000);
		assertThat(uploadWithMoreData).as("the 2 uploads").isNotEqualTo(upload);

		CleanCopy copy = images.cleanCopy(upload, PNG);
		CleanCopy copyWithMoreData = images.cleanCopy(uploadWithMoreData, PNG);

		assertThat(copy).isInstanceOf(CleanCopy.Png.class);
		assertThat(copyWithMoreData).isInstanceOf(CleanCopy.Png.class);
		assertThat(((CleanCopy.Png) copyWithMoreData).bytes()).as("the kept PNG")
			.isEqualTo(((CleanCopy.Png) copy).bytes());
		assertThat(((CleanCopy.Png) copyWithMoreData).fingerprint()).as("the fingerprint")
			.isEqualTo(((CleanCopy.Png) copy).fingerprint());
	}

	@Test
	void cleanCopyGivesADifferentFingerprintWhenTheImagesDiffer() {
		byte[] upload = ImageFiles.png(100, 50, 0);
		byte[] otherUpload = ImageFiles.png(100, 50, 1);

		String fingerprint = fingerprintOf(images.cleanCopy(upload, PNG));
		String fingerprintOfTheOtherUpload = fingerprintOf(images.cleanCopy(otherUpload, PNG));

		assertThat(fingerprintOfTheOtherUpload).isNotEqualTo(fingerprint);
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2, 3, 4, 5, 6, 7 })
	void cleanCopyGivesAFingerprintOf22CharactersOfBase64UrlWhenTheUploadIsAnImage(int shade) {
		assertThat(fingerprintOf(images.cleanCopy(ImageFiles.png(10, 10, shade), PNG))).matches(FINGERPRINT_FORM);
	}

	/** @return the fingerprint of a clean copy that is a PNG */
	private static String fingerprintOf(CleanCopy copy) {
		assertThat(copy).isInstanceOf(CleanCopy.Png.class);
		return ((CleanCopy.Png) copy).fingerprint();
	}

	/** The clean copy is a PNG file of the size. */
	private static void assertPng(CleanCopy copy, int width, int height) {
		assertThat(copy).isInstanceOf(CleanCopy.Png.class);
		byte[] png = ((CleanCopy.Png) copy).bytes();
		assertThat(ImageFiles.isPng(png)).as("the signature of a PNG file").isTrue();
		BufferedImage image = ImageFiles.read(png);
		assertThat(image.getWidth()).as("the width").isEqualTo(width);
		assertThat(image.getHeight()).as("the height").isEqualTo(height);
	}

}
