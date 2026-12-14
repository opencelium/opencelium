package io.opencelium.core.icon.image;

import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.assertion.ImageAssertions;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.ImageFiles.Quadrant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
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
 * <p>
 * The clean copy shows a JPEG photo upright by its EXIF orientation; a damaged EXIF segment turns nothing and refuses
 * nothing. The PNG holds no metadata of the upload: no EXIF data, no GPS position, no text and no colour profile. A
 * JPEG with a colour profile gives its colours in sRGB. A transparent area stays transparent, and an animated PNG gives
 * its first frame and no animation. A 4096 × 4096 image decodes at a reduced size, a compressed chunk of a PNG is not
 * inflated, and the clean copy writes no cache file to a disk.
 * <p>
 * Core decodes only a limited number of uploads at the same time. Each decode takes a place and gives it back when it
 * ends, also when the decoder refuses the image. An upload without a free place waits for one; an upload that gets no
 * place in the wait is busy and holds no place. A refusal from the header of the file comes before a decode, so it
 * needs no place. The tests of the limit give the clean copy the places and the wait through its constructor, and take
 * places themselves, so that no test waits the 5 seconds of the application.
 */
class IconImagesTest {

	private static final String PNG = "image/png";

	private static final String JPEG = "image/jpeg";

	/** The form of a fingerprint: 22 characters of base64url, without padding. */
	private static final String FINGERPRINT_FORM = "[A-Za-z0-9_-]{22}";

	/**
	 * The largest number of bytes that 1 clean copy allocates: half of the 48 MB of 1 full raster of a 4096 × 4096
	 * image with 3 bytes for each pixel.
	 */
	private static final long MAX_ALLOCATED_BYTES = 24L * 1_048_576;

	/** The size of the data of a compressed chunk after an inflate: more than {@link #MAX_ALLOCATED_BYTES}. */
	private static final int INFLATED_CHUNK_MEGABYTES = 64;

	/** The largest difference of a channel, 0 to 255, from the grey that a colour profile gives in sRGB. */
	private static final int SRGB_TOLERANCE = 8;

	/** A short wait for a free decode place, so that a busy upload ends fast. */
	private static final Duration SHORT_WAIT = Duration.ofMillis(200);

	/** The time in which an upload that waits for a decode place must not end. */
	private static final Duration WAITING = Duration.ofMillis(500);

	/**
	 * The wait for a free decode place in a test in which the test gives a place back, and the longest wait of the test
	 * for the result of an upload in another thread.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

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

	// The orientation, the metadata, the frames, the transparency and the colours of the clean copy.

	/**
	 * A camera stores a photo as its sensor reads it, and the EXIF orientation says how to show it. The photo has 4
	 * quadrants in 4 colours, so the test sees where each stored quadrant shows: the orientations 5 to 8 swap the width
	 * and the height. A smaller photo keeps its size, turned.
	 */
	@ParameterizedTest(name = "the orientation {2} of a {0} × {1} JPEG")
	@MethodSource("orientedPhotos")
	void cleanCopyGivesTheImageUprightWhenTheJpegHasAnExifOrientation(int width, int height, int orientation,
			int shownWidth, int shownHeight, Quadrant topLeft, Quadrant topRight, Quadrant bottomLeft,
			Quadrant bottomRight) {
		CleanCopy copy = images.cleanCopy(ImageFiles.photo(width, height, orientation), JPEG);

		BufferedImage image = assertPng(copy, shownWidth, shownHeight);
		ImageAssertions.assertQuadrants(image, topLeft, topRight, bottomLeft, bottomRight);
	}

	/**
	 * The quadrants of the stored photo that show at the top left, top right, bottom left and bottom right, from the
	 * definition of each value: the side where row 0 and column 0 of the stored image go.
	 */
	static Stream<Arguments> orientedPhotos() {
		return Stream.of(
				arguments(2000, 1000, 1, 256, 128, Quadrant.TOP_LEFT, Quadrant.TOP_RIGHT, Quadrant.BOTTOM_LEFT,
						Quadrant.BOTTOM_RIGHT),
				arguments(2000, 1000, 2, 256, 128, Quadrant.TOP_RIGHT, Quadrant.TOP_LEFT, Quadrant.BOTTOM_RIGHT,
						Quadrant.BOTTOM_LEFT),
				arguments(2000, 1000, 3, 256, 128, Quadrant.BOTTOM_RIGHT, Quadrant.BOTTOM_LEFT, Quadrant.TOP_RIGHT,
						Quadrant.TOP_LEFT),
				arguments(2000, 1000, 4, 256, 128, Quadrant.BOTTOM_LEFT, Quadrant.BOTTOM_RIGHT, Quadrant.TOP_LEFT,
						Quadrant.TOP_RIGHT),
				arguments(2000, 1000, 5, 128, 256, Quadrant.TOP_LEFT, Quadrant.BOTTOM_LEFT, Quadrant.TOP_RIGHT,
						Quadrant.BOTTOM_RIGHT),
				arguments(2000, 1000, 6, 128, 256, Quadrant.BOTTOM_LEFT, Quadrant.TOP_LEFT, Quadrant.BOTTOM_RIGHT,
						Quadrant.TOP_RIGHT),
				arguments(2000, 1000, 7, 128, 256, Quadrant.BOTTOM_RIGHT, Quadrant.TOP_RIGHT, Quadrant.BOTTOM_LEFT,
						Quadrant.TOP_LEFT),
				arguments(2000, 1000, 8, 128, 256, Quadrant.TOP_RIGHT, Quadrant.BOTTOM_RIGHT, Quadrant.TOP_LEFT,
						Quadrant.BOTTOM_LEFT),
				arguments(100, 50, 6, 50, 100, Quadrant.BOTTOM_LEFT, Quadrant.TOP_LEFT, Quadrant.BOTTOM_RIGHT,
						Quadrant.TOP_RIGHT),
				arguments(100, 50, 8, 50, 100, Quadrant.TOP_RIGHT, Quadrant.BOTTOM_RIGHT, Quadrant.TOP_LEFT,
						Quadrant.BOTTOM_LEFT));
	}

	/** A damaged EXIF segment turns nothing and refuses nothing: the clean copy shows the stored photo. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("damagedExifSegments")
	void cleanCopyGivesTheStoredImageWithoutATurnWhenTheExifSegmentIsDamaged(String description, byte[] exif) {
		CleanCopy copy = images.cleanCopy(ImageFiles.photo(2000, 1000, exif), JPEG);

		BufferedImage image = assertPng(copy, 256, 128);
		ImageAssertions.assertQuadrants(image, Quadrant.TOP_LEFT, Quadrant.TOP_RIGHT, Quadrant.BOTTOM_LEFT,
				Quadrant.BOTTOM_RIGHT);
	}

	/** EXIF data with the orientation 6 in big-endian order and 1 damage, and EXIF data with the orientation 9. */
	static Stream<Arguments> damagedExifSegments() {
		byte[] outside = ImageFiles.exif(ByteOrder.BIG_ENDIAN, 6);
		ByteBuffer.wrap(outside).putInt(ImageFiles.EXIF_TIFF_START + 4, outside.length);
		byte[] unknownByteOrder = ImageFiles.exif(ByteOrder.BIG_ENDIAN, 6);
		unknownByteOrder[ImageFiles.EXIF_TIFF_START] = 'X';
		unknownByteOrder[ImageFiles.EXIF_TIFF_START + 1] = 'X';
		// The TIFF header has 8 bytes; the segment ends in the first field of the first directory.
		byte[] cut = Arrays.copyOf(ImageFiles.exif(ByteOrder.BIG_ENDIAN, 6), ImageFiles.EXIF_TIFF_START + 12);
		return Stream.of(arguments("the first directory after the end of the segment", outside),
				arguments("an unknown byte order", unknownByteOrder),
				arguments("a segment that ends in the first directory", cut),
				arguments("the orientation 9", ImageFiles.exif(ByteOrder.BIG_ENDIAN, 9)));
	}

	/**
	 * The clean copy is a new PNG with the pixels only: no chunk of EXIF data, of a text, of a colour profile or of a
	 * time, and no text of the metadata of the upload.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("uploadsWithMetadata")
	void cleanCopyGivesAPngWithoutTheMetadataOfTheUploadWhenTheUploadHasMetadata(String description, byte[] upload,
			String mediaType) {
		byte[] text = ImageFiles.METADATA_TEXT.getBytes(StandardCharsets.US_ASCII);
		assertThat(Bytes.contains(upload, text)).as("the text of the metadata in the upload").isTrue();

		CleanCopy copy = images.cleanCopy(upload, mediaType);

		assertThat(copy).isInstanceOf(CleanCopy.Png.class);
		byte[] png = ((CleanCopy.Png) copy).bytes();
		assertThat(ImageFiles.chunkTypesOf(png)).as("the chunk types of the PNG")
			.doesNotContainAnyElementsOf(ImageFiles.METADATA_CHUNK_TYPES);
		assertThat(Bytes.contains(png, text)).as("the text of the metadata in the PNG").isFalse();
	}

	static Stream<Arguments> uploadsWithMetadata() {
		return Stream.of(
				arguments("a JPEG photo with EXIF data and a GPS position", ImageFiles.photo(2000, 1000, 6), JPEG),
				arguments("a smaller JPEG photo with EXIF data in little-endian order",
						ImageFiles.photo(100, 50, ImageFiles.exif(ByteOrder.LITTLE_ENDIAN, 1)), JPEG),
				arguments("a PNG with a text, a colour profile and EXIF data", ImageFiles.pngWithMetadata(2000, 1000),
						PNG),
				arguments("a smaller PNG with a text, a colour profile and EXIF data",
						ImageFiles.pngWithMetadata(100, 50), PNG));
	}

	/** The first frame shows the 4 quadrants, and the second frame is white. */
	@ParameterizedTest(name = "a {0} × {1} animated PNG")
	@CsvSource({ "400, 200, 256, 128", "100, 50, 100, 50" })
	void cleanCopyGivesTheFirstFrameWithoutAnAnimationWhenThePngIsAnimated(int width, int height, int shownWidth,
			int shownHeight) {
		byte[] upload = ImageFiles.animatedPng(width, height);
		assertThat(ImageFiles.chunkTypesOf(upload)).as("the chunk types of the upload")
			.containsAll(ImageFiles.ANIMATION_CHUNK_TYPES);

		CleanCopy copy = images.cleanCopy(upload, PNG);

		BufferedImage image = assertPng(copy, shownWidth, shownHeight);
		ImageAssertions.assertQuadrants(image, Quadrant.TOP_LEFT, Quadrant.TOP_RIGHT, Quadrant.BOTTOM_LEFT,
				Quadrant.BOTTOM_RIGHT);
		assertThat(ImageFiles.chunkTypesOf(((CleanCopy.Png) copy).bytes())).as("the chunk types of the PNG")
			.doesNotContainAnyElementsOf(ImageFiles.ANIMATION_CHUNK_TYPES);
	}

	/** The left half of the upload is transparent, and its right half is opaque. */
	@ParameterizedTest(name = "a {0} × {1} PNG")
	@CsvSource({ "2000, 1000, 256, 128", "100, 50, 100, 50" })
	void cleanCopyKeepsTheTransparentAreaWhenThePngHasAnAlphaChannel(int width, int height, int shownWidth,
			int shownHeight) {
		CleanCopy copy = images.cleanCopy(ImageFiles.transparentPng(width, height), PNG);

		BufferedImage image = assertPng(copy, shownWidth, shownHeight);
		assertThat(image.getRGB(shownWidth / 4, shownHeight / 2) >>> 24).as("the alpha of the transparent half")
			.isZero();
		assertThat(image.getRGB(shownWidth * 3 / 4, shownHeight / 2) >>> 24).as("the alpha of the opaque half")
			.isEqualTo(255);
	}

	/**
	 * The stored values of the JPEG are linear light, as its colour profile says. The clean copy gives the colours in
	 * sRGB, so the grey shows as bright as in the upload: the stored value 128 is about 188 in sRGB.
	 */
	@ParameterizedTest(name = "a {0} × {1} JPEG")
	@CsvSource({ "2000, 1000, 256, 128", "100, 50, 100, 50" })
	void cleanCopyGivesTheColoursInSrgbWhenTheJpegHasAColourProfile(int width, int height, int shownWidth,
			int shownHeight) {
		int stored = 128;
		float[] srgb = ColorSpace.getInstance(ColorSpace.CS_LINEAR_RGB)
			.toRGB(new float[] { stored / 255f, stored / 255f, stored / 255f });
		int grey = Math.round(srgb[0] * 255);

		CleanCopy copy = images.cleanCopy(ImageFiles.jpegWithLinearRgbProfile(width, height, stored), JPEG);

		BufferedImage image = assertPng(copy, shownWidth, shownHeight);
		ImageAssertions.assertColourNear(image, shownWidth / 2, shownHeight / 2, grey << 16 | grey << 8 | grey,
				SRGB_TOLERANCE);
	}

	// The memory and the disk of the clean copy.

	/**
	 * A full decode of a 4096 × 4096 image makes a raster of 48 MB or more, for each upload at the same time. The clean
	 * copy decodes such an image at a reduced size and allocates less than half of that, also for a photo that it turns.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("largestImages")
	void cleanCopyAllocatesLessThan24MbWhenTheImageHas4096By4096Pixels(String description, byte[] upload,
			String mediaType) {
		Allocated allocated = allocatedBy(upload, mediaType);

		assertPng(allocated.copy(), 256, 256);
		assertThat(allocated.bytes()).as("the bytes that the clean copy allocated").isLessThan(MAX_ALLOCATED_BYTES);
	}

	static Stream<Arguments> largestImages() {
		return Stream.of(arguments("a 4096 × 4096 PNG", ImageFiles.png(4096, 4096), PNG),
				arguments("a 4096 × 4096 JPEG photo with the orientation 6", ImageFiles.photo(4096, 4096, 6), JPEG));
	}

	/**
	 * A compressed chunk of a PNG file can inflate to much more than the file. The clean copy inflates neither a
	 * compressed text nor a colour profile, so it allocates far less than the inflated data.
	 */
	@ParameterizedTest(name = "a chunk {0}")
	@ValueSource(strings = { "zTXt", "iCCP" })
	void cleanCopyAllocatesLessThan24MbWhenThePngHasACompressedChunkThatInflatesTo64Mb(String chunkType) {
		byte[] upload = ImageFiles.pngWithCompressedChunk(100, 50, chunkType, INFLATED_CHUNK_MEGABYTES);

		Allocated allocated = allocatedBy(upload, PNG);

		assertPng(allocated.copy(), 100, 50);
		assertThat(allocated.bytes()).as("the bytes that the clean copy allocated").isLessThan(MAX_ALLOCATED_BYTES);
	}

	/**
	 * By default, the image I/O keeps the cache of a stream in a file of its cache folder, and it deletes the file when
	 * the stream closes, so an empty folder after the clean copy alone shows nothing. The cache folder of the test does
	 * not exist when the clean copy runs, and a stream with a file cache accepts only an existing folder: each such
	 * stream fails with an exception, for each user of the system, and the clean copy then gives no PNG.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("uploadsForTheCacheFolder")
	void cleanCopyGivesAPngWithoutACacheFileWhenTheCacheFolderDoesNotExist(String description, byte[] upload,
			String mediaType, @TempDir Path tempFolder) throws IOException {
		Path cacheFolder = Files.createDirectory(tempFolder.resolve("cache"));
		File previousFolder = ImageIO.getCacheDirectory();
		boolean previousUseCache = ImageIO.getUseCache();
		CleanCopy copy;
		try {
			ImageIO.setUseCache(true);
			// The image I/O takes only an existing folder as its cache folder, so the folder goes after the setting.
			ImageIO.setCacheDirectory(cacheFolder.toFile());
			Files.delete(cacheFolder);
			copy = images.cleanCopy(upload, mediaType);
		}
		finally {
			ImageIO.setCacheDirectory(previousFolder);
			ImageIO.setUseCache(previousUseCache);
		}

		assertThat(copy).isInstanceOf(CleanCopy.Png.class);
		try (Stream<Path> entries = Files.list(tempFolder)) {
			assertThat(entries).as("the files and folders in the temporary folder").isEmpty();
		}
	}

	static Stream<Arguments> uploadsForTheCacheFolder() {
		return Stream.of(arguments("a 2000 × 1000 PNG", ImageFiles.png(2000, 1000), PNG),
				arguments("a 2000 × 1000 JPEG photo with the orientation 6", ImageFiles.photo(2000, 1000, 6), JPEG));
	}

	// The decodes at the same time.

	/**
	 * The test takes each of the 2 places, so the upload gets no place: it waits the whole wait, and then it is busy.
	 * The busy upload gives back no place that it did not take, so no place is free after it. The clean copy runs in
	 * another thread and must end within the timeout, so that a wait far longer than the short wait fails the test.
	 *
	 * @param description the case of the table
	 * @param upload      an image that core decodes
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("decodedImages")
	void cleanCopyGivesBusyAfterTheWaitWhenEachDecodePlaceStaysTaken(String description, byte[] upload,
			String mediaType) {
		Semaphore places = new Semaphore(2);
		places.acquireUninterruptibly(2);
		IconImages limited = new IconImages(places, SHORT_WAIT);

		long start = System.nanoTime();
		CleanCopy copy = assertTimeoutPreemptively(TIMEOUT, () -> limited.cleanCopy(upload, mediaType));
		Duration waited = Duration.ofNanos(System.nanoTime() - start);

		assertThat(copy).isInstanceOf(CleanCopy.Busy.class);
		assertThat(waited).as("the wait of the upload").isGreaterThanOrEqualTo(SHORT_WAIT);
		assertThat(places.availablePermits()).as("the free places after the busy upload").isZero();
	}

	static Stream<Arguments> decodedImages() {
		return Stream.of(arguments("a 100 × 50 PNG", ImageFiles.png(100, 50), PNG),
				arguments("a 100 × 50 JPEG", ImageFiles.jpeg(100, 50), JPEG));
	}

	/**
	 * The test takes each of the 2 places, so the upload waits. The test gives back 1 place within the wait, and the
	 * upload gets it and gives the PNG.
	 */
	@Test
	void cleanCopyGivesAPngWhenADecodePlaceGetsFreeWithinTheWait() throws Exception {
		Semaphore places = new Semaphore(2);
		places.acquireUninterruptibly(2);
		IconImages limited = new IconImages(places, TIMEOUT);
		byte[] upload = ImageFiles.png(100, 50);

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<CleanCopy> copy = threads.submit(() -> limited.cleanCopy(upload, PNG));
			assertWaitsForAPlace(copy);
			places.release();

			assertPng(resultOf(copy), 100, 50);
		}
	}

	/**
	 * The clean copy has 1 place, and the test takes it, so the upload waits. The test gives the place back, the upload
	 * takes it for its decode, and after the decode exactly the 1 place is free again, also when the decoder refused the
	 * image: a place that the upload did not give back, or gave back 2 times, fails the test.
	 *
	 * @param description the case of the table
	 * @param upload      an image that core decodes
	 * @param result      the result of the decode
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("decodeResults")
	void cleanCopyGivesItsDecodePlaceBackWhenTheDecodeEnds(String description, byte[] upload, String mediaType,
			Class<? extends CleanCopy> result) throws Exception {
		Semaphore places = new Semaphore(1);
		places.acquireUninterruptibly();
		IconImages limited = new IconImages(places, TIMEOUT);

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<CleanCopy> copy = threads.submit(() -> limited.cleanCopy(upload, mediaType));
			assertWaitsForAPlace(copy);
			places.release();

			assertThat(resultOf(copy)).isInstanceOf(result);
		}
		assertThat(places.availablePermits()).as("the free places after the decode").isEqualTo(1);
	}

	/** A PNG that the decoder reads, and a PNG with a complete header that ends in its pixel data, which it refuses. */
	static Stream<Arguments> decodeResults() {
		return Stream.of(arguments("a 100 × 50 PNG", ImageFiles.png(100, 50), PNG, CleanCopy.Png.class),
				arguments("a damaged PNG", ImageFiles.damagedPng(), PNG, CleanCopy.NotSupported.class));
	}

	/**
	 * The test takes each of the 2 places, and the wait is short. A refusal from the header of the file comes before a
	 * decode, so the upload gets that refusal and not the busy result.
	 *
	 * @param description the case of the table
	 * @param upload      a file that the header check refuses
	 * @param result      the refusal
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("headerRefusals")
	void cleanCopyGivesTheRefusalOfTheHeaderWhenEachDecodePlaceIsTaken(String description, byte[] upload,
			String mediaType, Class<? extends CleanCopy> result) {
		Semaphore places = new Semaphore(2);
		places.acquireUninterruptibly(2);
		IconImages limited = new IconImages(places, SHORT_WAIT);

		assertThat(limited.cleanCopy(upload, mediaType)).isInstanceOf(result);
	}

	static Stream<Arguments> headerRefusals() {
		return Stream.of(
				arguments("a PNG header of 5000 × 5000", ImageFiles.pngHeader(5000, 5000), PNG,
						CleanCopy.TooLarge.class),
				arguments("a GIF as image/png", ImageFiles.gif(200, 100), PNG, CleanCopy.NotSupported.class),
				arguments("a CMYK JPEG", ImageFiles.cmykJpeg(), JPEG, CleanCopy.NotSupported.class),
				arguments("a JPEG with 31 scans", ImageFiles.jpegWithScans(64, 64, 31), JPEG,
						CleanCopy.NotSupported.class),
				arguments("a PNG as image/gif", ImageFiles.png(100, 50), "image/gif", CleanCopy.NotSupported.class));
	}

	/** The upload in the other thread gives no result while the test holds the places: it waits for a place. */
	private static void assertWaitsForAPlace(Future<CleanCopy> copy) {
		assertThatThrownBy(() -> copy.get(WAITING.toMillis(), TimeUnit.MILLISECONDS))
			.as("the result of the upload in %d ms while each place is taken", WAITING.toMillis())
			.isInstanceOf(TimeoutException.class);
	}

	/** @return the result of the upload in the other thread, which must come within the timeout */
	private static CleanCopy resultOf(Future<CleanCopy> copy)
			throws InterruptedException, ExecutionException, TimeoutException {
		return copy.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
	}

	/** @return the fingerprint of a clean copy that is a PNG */
	private static String fingerprintOf(CleanCopy copy) {
		assertThat(copy).isInstanceOf(CleanCopy.Png.class);
		return ((CleanCopy.Png) copy).fingerprint();
	}

	/**
	 * The clean copy is a PNG file of the size.
	 *
	 * @return the decoded PNG
	 */
	private static BufferedImage assertPng(CleanCopy copy, int width, int height) {
		assertThat(copy).isInstanceOf(CleanCopy.Png.class);
		byte[] png = ((CleanCopy.Png) copy).bytes();
		assertThat(ImageFiles.isPng(png)).as("the signature of a PNG file").isTrue();
		BufferedImage image = ImageFiles.read(png);
		assertThat(image.getWidth()).as("the width").isEqualTo(width);
		assertThat(image.getHeight()).as("the height").isEqualTo(height);
		return image;
	}

	/**
	 * Makes the clean copy in the thread of the test and counts the bytes that it allocates in that thread. A clean copy
	 * of a small PNG and of a small JPEG photo comes first, so that the count holds no first load of the image I/O.
	 */
	private Allocated allocatedBy(byte[] upload, String mediaType) {
		images.cleanCopy(ImageFiles.png(16, 16), PNG);
		images.cleanCopy(ImageFiles.photo(16, 16, 6), JPEG);
		ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		assertThat(threads.isThreadAllocatedMemoryEnabled()).as("the count of the allocated bytes of a thread").isTrue();
		long allocatedBefore = threads.getCurrentThreadAllocatedBytes();
		CleanCopy copy = images.cleanCopy(upload, mediaType);
		return new Allocated(copy, threads.getCurrentThreadAllocatedBytes() - allocatedBefore);
	}

	/**
	 * A clean copy and the bytes that it allocated.
	 *
	 * @param copy  the result of the clean copy
	 * @param bytes the bytes that the clean copy allocated in the thread of the test
	 */
	private record Allocated(CleanCopy copy, long bytes) {

	}

}
