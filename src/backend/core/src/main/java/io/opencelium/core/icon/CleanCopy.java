package io.opencelium.core.icon;

import java.util.Objects;

/** The result of the clean copy of an uploaded image. */
sealed interface CleanCopy {

	/**
	 * The upload is a PNG or a JPEG image that core reads. The record also carries the PNG that core keeps, with its
	 * fingerprint, from the store to the endpoint.
	 *
	 * @param bytes       the new PNG, which fits in 256 × 256 pixels. The record keeps its own copy of the array and
	 *                    gives a copy, so that no caller changes the PNG.
	 * @param fingerprint the fingerprint of the new PNG: 22 characters of base64url. 2 equal PNG files give the same
	 *                    fingerprint, and a different PNG gives a different fingerprint.
	 */
	record Png(byte[] bytes, String fingerprint) implements CleanCopy {

		public Png {
			Objects.requireNonNull(fingerprint, "fingerprint");
			bytes = bytes.clone();
		}

		@Override
		public byte[] bytes() {
			return bytes.clone();
		}

		/** Without the bytes: the PNG is the picture of a person. */
		@Override
		public String toString() {
			return "Png[fingerprint=" + fingerprint + "]";
		}

	}

	/** The width or the height in the header of the image is above 4096 pixels. */
	record TooLarge() implements CleanCopy {

	}

	/**
	 * The request has no header {@code Content-Type}, the header names another media type than PNG or JPEG, the
	 * content is no PNG and no JPEG, the image is damaged, the JPEG has CMYK colours or a marker code that core does not
	 * accept, or the JPEG has more than {@value IconImages#MAX_JPEG_SCANS} scans.
	 */
	record NotSupported() implements CleanCopy {

	}

	/**
	 * Each place for a decode stayed taken for the whole wait of the upload, so core did not decode it. The upload holds
	 * no place.
	 */
	record Busy() implements CleanCopy {

	}

}
