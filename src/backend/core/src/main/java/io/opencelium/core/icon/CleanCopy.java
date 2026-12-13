package io.opencelium.core.icon;

/** The result of the clean copy of an uploaded image. */
sealed interface CleanCopy {

	/**
	 * The upload is a PNG or a JPEG image that core reads.
	 *
	 * @param bytes       the new PNG, which fits in 256 × 256 pixels
	 * @param fingerprint the fingerprint of the new PNG: 22 characters of base64url. 2 equal PNG files give the same
	 *                    fingerprint, and a different PNG gives a different fingerprint.
	 */
	record Png(byte[] bytes, String fingerprint) implements CleanCopy {

	}

	/** The width or the height in the header of the image is above 4096 pixels. */
	record TooLarge() implements CleanCopy {

	}

	/**
	 * The request has no header {@code Content-Type}, the header names another media type than PNG or JPEG, the
	 * content is no PNG and no JPEG, the image is damaged, or the JPEG has CMYK colours.
	 */
	record NotSupported() implements CleanCopy {

	}

}
