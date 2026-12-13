package io.opencelium.core.icon;

import org.springframework.stereotype.Component;

/**
 * The clean copy of an uploaded image, with its fingerprint. The upload is a PNG or a JPEG file with the header
 * {@code Content-Type} {@code image/png} or {@code image/jpeg}; the content gives the format, so a JPEG with the header
 * {@code image/png} is valid. The clean copy is a new PNG that fits in 256 × 256 pixels with the aspect ratio of the
 * upload, and a smaller image keeps its size. The width and the height in the header of the file must be 4096 pixels
 * or less, and they are read before a decode, so that a small file cannot make core decode a very large image.
 */
@Component
final class IconImages {

	/**
	 * @param upload    the body of the request, at most 5 MB
	 * @param mediaType the value of the header {@code Content-Type} of the request, or {@code null} without the header.
	 *                  The type and the subtype are compared without a difference between upper case and lower case,
	 *                  and the parameters of the media type do not apply.
	 * @return the new PNG with its fingerprint; {@link CleanCopy.TooLarge} for an image above 4096 pixels;
	 *         {@link CleanCopy.NotSupported} without a media type, for another media type, another format, a damaged
	 *         image and a JPEG with CMYK colours
	 */
	CleanCopy cleanCopy(byte[] upload, String mediaType) {
		throw new UnsupportedOperationException();
	}

}
