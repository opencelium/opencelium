package io.opencelium.core.icon;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;

import javax.imageio.ImageIO;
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
 * upload, and a smaller image keeps its size. The width and the height in the header of the file must be 4096 pixels
 * or less, and they are read before a decode, so that a small file cannot make core decode a very large image. The
 * decoder also gives its own width and height before it decodes, and core compares them with the limit too: the size
 * that counts is the size that the decoder reads, whatever another reader of the file finds.
 * <p>
 * A JPEG file has at most {@value #MAX_JPEG_SCANS} scans. Each scan of a progressive file is 1 more pass of the decoder
 * over the whole image, and a small file can hold many scans. A colour image of 4096 × 4096 pixels takes the decoder
 * about 1.3 s of processor time with 30 scans and about 4.4 s with 100 scans, and a normal progressive file has about
 * 10 scans and takes about 0.45 s.
 * <p>
 * The signature of the file picks the 1 image reader that decodes it, so the image I/O of the JDK never selects a
 * reader from the content, which would also read a GIF, a BMP or a TIFF file. Each reader and the writer work on a
 * stream in memory, because the default streams of the image I/O keep a cache in a temporary file. Besides a file that
 * the header walk refuses, only an exception of the decoder makes an image damaged. The log line of such an exception
 * holds its class and nothing of the image, because the image is the picture of a person.
 */
@Component
final class IconImages {

	/** The largest width and height in pixels that the header of an upload declares. */
	static final int MAX_UPLOAD_PIXELS = 4096;

	/** The largest number of scans of a JPEG file. */
	static final int MAX_JPEG_SCANS = 30;

	/** The width and the height in pixels that the clean copy fits in. */
	static final int ICON_PIXELS = 256;

	/** The first bytes of the SHA-256 hash that make the fingerprint: 128 bits, 22 characters of base64url. */
	private static final int FINGERPRINT_BYTES = 16;

	private static final Log log = LogFactory.getLog(IconImages.class);

	/**
	 * @param upload    the body of the request, at most 5 MB
	 * @param mediaType the value of the header {@code Content-Type} of the request, or {@code null} without the header.
	 *                  The type and the subtype are compared without a difference between upper case and lower case,
	 *                  and the parameters of the media type do not apply.
	 * @return the new PNG with its fingerprint; {@link CleanCopy.TooLarge} for an image above 4096 pixels;
	 *         {@link CleanCopy.NotSupported} without a media type, for another media type, another format, a damaged
	 *         image, a JPEG with CMYK colours, a JPEG with a marker code that core does not accept and a JPEG with more
	 *         than {@value #MAX_JPEG_SCANS} scans
	 */
	CleanCopy cleanCopy(byte[] upload, String mediaType) {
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
		return switch (decode(upload, header.format())) {
			case Decoded.Image decoded -> png(fit(decoded.image()));
			case Decoded.TooLarge tooLarge -> new CleanCopy.TooLarge();
			case Decoded.Refused refused -> new CleanCopy.NotSupported();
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
	 * Decodes the whole image with the reader of the format, after a check of the size that the reader gives. The reader
	 * ignores the metadata of the file, so it inflates no text chunk and no colour profile of a PNG file.
	 */
	private static Decoded decode(byte[] upload, ImageHeader.Format format) {
		ImageReader reader = ImageIO.getImageReadersByFormatName(format.readerName()).next();
		try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(upload))) {
			reader.setInput(input, true, true);
			if (reader.getWidth(0) > MAX_UPLOAD_PIXELS || reader.getHeight(0) > MAX_UPLOAD_PIXELS) {
				return new Decoded.TooLarge();
			}
			return new Decoded.Image(reader.read(0));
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

		/** The decoder read the whole image. */
		record Image(BufferedImage image) implements Decoded {

		}

		/** The size that the decoder gives is above the limit, so the decoder read no pixel. */
		record TooLarge() implements Decoded {

		}

		/** The decoder, or its check of the size, threw an exception. */
		record Refused() implements Decoded {

		}

	}

}
