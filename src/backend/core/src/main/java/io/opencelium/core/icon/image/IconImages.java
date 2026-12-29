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
 * Makes the clean copy of an uploaded image. The content gives the format, so a JPEG with the media type
 * {@code image/png} is valid. The copy is a new PNG with only the pixels, so no metadata of the upload stays in it.
 * <p>
 * A small file can make core decode a very large image. So the limits are examined with the header of the file before a
 * decode, and with the size that the decoder gives: the size that counts is the size that the decoder reads, whatever
 * another reader of the file finds.
 */
@Component
public final class IconImages {

	/** For the width and for the height. */
	public static final int MAX_UPLOAD_PIXELS = 4096;

	/**
	 * Each scan of a progressive file is 1 more pass of the decoder over the whole image, and a small file can hold
	 * many scans. A colour image of 4096 × 4096 pixels takes the decoder about 1.3 s of processor time with 30 scans
	 * and about 4.4 s with 100 scans. A normal progressive file has about 10 scans.
	 */
	public static final int MAX_JPEG_SCANS = 30;

	/** For the width and for the height. */
	static final int ICON_PIXELS = 256;

	/**
	 * For the long side. A full raster of 4096 × 4096 pixels is 48 MB or more, so the decoder reads only each n-th
	 * pixel of each n-th row of a larger image. The decoded long side is then at least 512 pixels, so the fit to
	 * {@value #ICON_PIXELS} pixels shrinks it by a factor of 2 or more.
	 */
	static final int MAX_DECODED_PIXELS = 1023;

	/**
	 * For a JPEG file with more than 1 scan, the decoder keeps the coefficients of the whole image in native memory:
	 * about 96 MB at 4096 × 4096 pixels, also for a very small file. Source subsampling does not limit this memory.
	 */
	static final int MAX_PARALLEL_DECODES = 2;

	static final Duration MAX_DECODE_WAIT = Duration.ofSeconds(5);

	/** 128 bits of the SHA-256 hash, which are 22 characters of base64url. */
	private static final int FINGERPRINT_BYTES = 16;

	private static final Log log = LogFactory.getLog(IconImages.class);

	private final Semaphore decodePlaces;

	private final Duration decodeWait;

	/** The semaphore is fair, so that no later upload takes the place of an upload that waits longer. */
	IconImages() {
		this(new Semaphore(MAX_PARALLEL_DECODES, true), MAX_DECODE_WAIT);
	}

	IconImages(Semaphore decodePlaces, Duration decodeWait) {
		this.decodePlaces = decodePlaces;
		this.decodeWait = decodeWait;
	}

	/**
	 * The checks of the header come before the wait for a decode place, so a refusal of the header never waits.
	 *
	 * @param upload    the body of the request; the caller limits its size
	 * @param mediaType the header {@code Content-Type} of the request, or {@code null} without the header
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
	 * Only the decode holds a place. The fit and the encode work on the raster in the Java heap, which the subsampling
	 * keeps small.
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
	 * An interrupted thread keeps its interrupt flag and gets no place, because a thread that must stop does not start
	 * a decode.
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
	 * The signature of the file picks the reader. A selection by the image I/O of the JDK would also read a GIF, a BMP
	 * or a TIFF file. The reader ignores the metadata, so it inflates no text chunk and no colour profile of a PNG
	 * file. The stream is in memory, because the default streams keep a cache in a temporary file. The log line holds
	 * only the class of the exception, because the image is the picture of a person.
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

	private static int subsamplingStep(int longSide) {
		return Math.max(1, Math.ceilDiv(longSide, MAX_DECODED_PIXELS));
	}

	private static CleanCopy.Png png(BufferedImage image) {
		byte[] png = encodePng(image);
		return new CleanCopy.Png(png, fingerprintOf(png));
	}

	/**
	 * The new image is in sRGB with an alpha channel, so that a transparent area stays transparent and the colour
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

	/** The stream is in memory, because the default stream keeps a cache in a temporary file. */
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
	 * The fingerprint is no proof of anything and uses no key: it only tells a changed icon from an unchanged one.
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

	private sealed interface Decoded {

		record Image(BufferedImage image) implements Decoded {

		}

		record TooLarge() implements Decoded {

		}

		record Refused() implements Decoded {

		}

		record Busy() implements Decoded {

		}

	}

}
