package io.opencelium.core.icon.image;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/**
 * The clean copy of an uploaded image, with its fingerprint. The upload is a PNG or a JPEG file with the header
 * {@code Content-Type} {@code image/png} or {@code image/jpeg}; the content gives the format, so a JPEG with the header
 * {@code image/png} is valid. The clean copy is a new PNG that fits in 256 × 256 pixels with the aspect ratio of the
 * upload, and a smaller image keeps its size. A JPEG photo shows upright: the clean copy turns it by the EXIF
 * orientation that the walk over the JPEG segments finds, and a PNG file is never turned. The new PNG holds only the
 * pixels, so nothing of the metadata of the upload stays in it. The width and the height in the header of the file must
 * be 4096 pixels or less, and they are read before a decode, so that a small file cannot make core decode a very large
 * image. The decoder also gives its own width and height before it decodes, and core compares them with the limit too:
 * the size that counts is the size that the decoder reads, whatever another reader of the file finds.
 * <p>
 * A full raster of a 4096 × 4096 image is 48 MB or more, for each upload at the same time. So the decoder reads only
 * each n-th pixel of a row and each n-th row (source subsampling) when the long side of the image is more than
 * {@value #MAX_DECODED_PIXELS} pixels. The step n is the smallest that brings the long side to
 * {@value #MAX_DECODED_PIXELS} pixels or less, so the decoded long side is at least 512 pixels and the fit to 256
 * pixels shrinks it by a factor of 2 or more. An image with a long side of {@value #MAX_DECODED_PIXELS} pixels or less
 * decodes in full.
 * <p>
 * A JPEG file has at most {@value #MAX_JPEG_SCANS} scans. Each scan of a progressive file is 1 more pass of the decoder
 * over the whole image, and a small file can hold many scans. A colour image of 4096 × 4096 pixels takes the decoder
 * about 1.3 s of processor time with 30 scans and about 4.4 s with 100 scans, and a normal progressive file has about
 * 10 scans and takes about 0.45 s.
 * <p>
 * Source subsampling does not limit the memory outside the Java heap: for a JPEG file with more than 1 scan the decoder
 * keeps the coefficients of the whole image in native memory, about 96 MB at 4096 × 4096 pixels, also for a very small
 * file. So core decodes at most {@value #MAX_PARALLEL_DECODES} uploads at the same time. A decode takes 1 place from a
 * fixed number of places and gives it back when the decoder is disposed, with a result or with a refusal. An upload
 * waits at most {@link #MAX_DECODE_WAIT} for a place, in the order of arrival, and the upload that gets none is busy:
 * core decodes nothing of it, and the caller keeps nothing. Only the decode holds a place. The checks of the header
 * come first and take no place, so a refusal of the header never waits, and the fit and the encode work on the
 * raster that the decode left in the Java heap, which the subsampling keeps small.
 * <p>
 * The signature of the file picks the 1 image reader that decodes it, so the image I/O of the JDK never selects a
 * reader from the content, which would also read a GIF, a BMP or a TIFF file. Each reader and the writer work on a
 * stream in memory, because the default streams of the image I/O keep a cache in a temporary file. Besides a file that
 * the header walk refuses, only an exception of the decoder makes an image damaged. The log line of such an exception
 * holds its class and nothing of the image, because the image is the picture of a person.
 */
@Component
public final class IconImages {

	/** The largest width and height in pixels that the header of an upload declares. */
	public static final int MAX_UPLOAD_PIXELS = 4096;

	/** The largest number of scans of a JPEG file. */
	public static final int MAX_JPEG_SCANS = 30;

	/** The width and the height in pixels that the clean copy fits in. */
	static final int ICON_PIXELS = 256;

	/** The largest long side in pixels of a decoded image: a larger image decodes with source subsampling. */
	static final int MAX_DECODED_PIXELS = 1023;

	/** The largest number of uploads that core decodes at the same time. */
	static final int MAX_PARALLEL_DECODES = 2;

	/** The longest wait of an upload for a free decode place: after it, the upload is busy. */
	static final Duration MAX_DECODE_WAIT = Duration.ofSeconds(5);

	/** The first bytes of the SHA-256 hash that make the fingerprint: 128 bits, 22 characters of base64url. */
	private static final int FINGERPRINT_BYTES = 16;

	private static final Log log = LogFactory.getLog(IconImages.class);

	/** The places for a decode: each decode takes 1 place, and an upload without a free place waits for one. */
	private final Semaphore decodePlaces;

	/** The longest wait of an upload for a free place. */
	private final Duration decodeWait;

	/**
	 * The clean copy of the application: {@value #MAX_PARALLEL_DECODES} places for a decode, given in the order of
	 * arrival so that no later upload takes the place of an upload that waits longer, and a wait of
	 * {@link #MAX_DECODE_WAIT} for a free place.
	 */
	IconImages() {
		this(new Semaphore(MAX_PARALLEL_DECODES, true), MAX_DECODE_WAIT);
	}

	/**
	 * @param decodePlaces the places for a decode: a decode takes 1 place and gives it back when it ends
	 * @param decodeWait   the longest wait of an upload for a free place; an upload that gets no place in this time is
	 *                     busy
	 */
	IconImages(Semaphore decodePlaces, Duration decodeWait) {
		this.decodePlaces = decodePlaces;
		this.decodeWait = decodeWait;
	}

	/**
	 * @param upload    the body of the request, at most 5 MB
	 * @param mediaType the value of the header {@code Content-Type} of the request, or {@code null} without the header.
	 *                  The type and the subtype are compared without a difference between upper case and lower case,
	 *                  and the parameters of the media type do not apply.
	 * @return the new PNG with its fingerprint; {@link CleanCopy.TooLarge} for an image above 4096 pixels;
	 *         {@link CleanCopy.NotSupported} without a media type, for another media type, another format, a damaged
	 *         image, a JPEG with CMYK colours, a JPEG with a marker code that core does not accept and a JPEG with more
	 *         than {@value #MAX_JPEG_SCANS} scans; {@link CleanCopy.Busy} when no decode place got free within
	 *         {@link #MAX_DECODE_WAIT}, or when the thread was interrupted while it waited. The checks of the header
	 *         come before the wait, so only an image that core decodes can be busy.
	 */
	public CleanCopy cleanCopy(byte[] upload, String mediaType) {
		if (!isPngOrJpeg(mediaType)) {
			return new CleanCopy.NotSupported();
		}
		Optional<ImageHeader> found = ImageHeader.of(upload);
		if (found.isEmpty()) {
			return new CleanCopy.NotSupported();
		}
		ImageHeader header = found.get();
		if (header.width() > MAX_UPLOAD_PIXELS || header.height() > MAX_UPLOAD_PIXELS) {
			return new CleanCopy.TooLarge();
		}
		if (header.hasCmykColours() || header.scans() > MAX_JPEG_SCANS) {
			return new CleanCopy.NotSupported();
		}
		return switch (decodeInAPlace(upload, header.format())) {
			case Decoded.Image decoded -> png(fit(header.orientation().upright(decoded.image())));
			case Decoded.TooLarge tooLarge -> new CleanCopy.TooLarge();
			case Decoded.Refused refused -> new CleanCopy.NotSupported();
			case Decoded.Busy busy -> new CleanCopy.Busy();
		};
	}

	private static boolean isPngOrJpeg(String mediaType) {
		if (mediaType == null) {
			return false;
		}
		try {
			MediaType type = MediaType.parseMediaType(mediaType);
			return MediaType.IMAGE_PNG.equalsTypeAndSubtype(type) || MediaType.IMAGE_JPEG.equalsTypeAndSubtype(type);
		}
		catch (InvalidMediaTypeException notAMediaType) {
			return false;
		}
	}

	/**
	 * Decodes the image in 1 of the places for a decode. The place goes back after the decode, whatever its result is,
	 * also when the decode throws an error that this class does not catch. A wait that ends without a place gives back
	 * nothing, because the upload took nothing.
	 */
	private Decoded decodeInAPlace(byte[] upload, ImageHeader.Format format) {
		if (!takeDecodePlace()) {
			return new Decoded.Busy();
		}
		try {
			return decode(upload, format);
		}
		finally {
			decodePlaces.release();
		}
	}

	/**
	 * Waits for a free place for at most the wait of this class. A thread that is interrupted during the wait stops the
	 * wait, keeps its interrupt flag for the code above, and gets no place, because a thread that must stop does not
	 * start a decode.
	 *
	 * @return {@code true} when the upload took a place, which it must give back
	 */
	private boolean takeDecodePlace() {
		try {
			return decodePlaces.tryAcquire(decodeWait.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/**
	 * Decodes the image with the reader of the format, after a check of the size that the reader gives, in full or with
	 * source subsampling. The reader ignores the metadata of the file, so it inflates no text chunk and no colour profile
	 * of a PNG file.
	 */
	private static Decoded decode(byte[] upload, ImageHeader.Format format) {
		ImageReader reader = ImageIO.getImageReadersByFormatName(format.readerName()).next();
		try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(upload))) {
			reader.setInput(input, true, true);
			int width = reader.getWidth(0);
			int height = reader.getHeight(0);
			if (width > MAX_UPLOAD_PIXELS || height > MAX_UPLOAD_PIXELS) {
				return new Decoded.TooLarge();
			}
			ImageReadParam parameters = reader.getDefaultReadParam();
			int step = subsamplingStep(Math.max(width, height));
			parameters.setSourceSubsampling(step, step, 0, 0);
			return new Decoded.Image(reader.read(0, parameters));
		}
		catch (IOException | RuntimeException refused) {
			log.warn("The decoder refused an uploaded image with an exception of the class "
					+ refused.getClass().getName() + ".");
			return new Decoded.Refused();
		}
		finally {
			reader.dispose();
		}
	}

	/** @return 1 for a long side of {@value #MAX_DECODED_PIXELS} pixels or less, else the smallest step that gets there */
	private static int subsamplingStep(int longSide) {
		return Math.max(1, Math.ceilDiv(longSide, MAX_DECODED_PIXELS));
	}

	private static CleanCopy.Png png(BufferedImage image) {
		byte[] png = encodePng(image);
		return new CleanCopy.Png(png, fingerprintOf(png));
	}

	/**
	 * The image in sRGB with an alpha channel, so that a transparent area of a PNG file stays transparent and the colour
	 * profile of the upload is gone. A larger image shrinks by up to half of its size in each step, because 1 step by a
	 * large factor skips pixels and gives a rough image.
	 */
	private static BufferedImage fit(BufferedImage image) {
		int width = image.getWidth();
		int height = image.getHeight();
		if (width <= ICON_PIXELS && height <= ICON_PIXELS) {
			return redrawn(image, width, height);
		}
		long longSide = Math.max(width, height);
		int targetWidth = (int) Math.max(1, Math.round((double) width * ICON_PIXELS / longSide));
		int targetHeight = (int) Math.max(1, Math.round((double) height * ICON_PIXELS / longSide));
		BufferedImage current = image;
		while (current.getWidth() > targetWidth || current.getHeight() > targetHeight) {
			current = redrawn(current, Math.max(targetWidth, (current.getWidth() + 1) / 2),
					Math.max(targetHeight, (current.getHeight() + 1) / 2));
		}
		return current;
	}

	private static BufferedImage redrawn(BufferedImage image, int width, int height) {
		BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = target.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			graphics.drawImage(image, 0, 0, width, height, null);
		}
		finally {
			graphics.dispose();
		}
		return target;
	}

	/** The PNG writer writes only the header, the pixel data and the end of the file: the new image has no metadata. */
	private static byte[] encodePng(BufferedImage image) {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		try (ImageOutputStream output = new MemoryCacheImageOutputStream(file)) {
			if (!ImageIO.write(image, "png", output)) {
				throw new IllegalStateException("The image I/O has no PNG writer.");
			}
		}
		catch (IOException ex) {
			throw new IllegalStateException("The PNG writer failed on a stream in memory.", ex);
		}
		return file.toByteArray();
	}

	/**
	 * The first 16 bytes of the SHA-256 hash of the PNG, in the base64url form without padding. The fingerprint is no
	 * proof of anything and uses no key: it only tells a changed icon from an unchanged one.
	 */
	private static String fingerprintOf(byte[] png) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(png);
			return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(hash, FINGERPRINT_BYTES));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Each JVM has SHA-256.", ex);
		}
	}

	/** What the decoder made of an upload. */
	private sealed interface Decoded {

		/** The decoder read the image, in full or each n-th pixel of each n-th row. */
		record Image(BufferedImage image) implements Decoded {

		}

		/** The size that the decoder gives is above the limit, so the decoder read no pixel. */
		record TooLarge() implements Decoded {

		}

		/** The decoder, or its check of the size, threw an exception. */
		record Refused() implements Decoded {

		}

		/** No place for a decode got free in time, so the decoder did not start. */
		record Busy() implements Decoded {

		}

	}

}
