package io.opencelium.core.icon.image;

import java.util.Objects;

public sealed interface CleanCopy {

	/**
	 * @param fingerprint 22 characters of base64url. 2 equal PNG files give the same fingerprint, and a different PNG
	 *                    gives a different fingerprint.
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

	/** The width or the height of the image is above {@value IconImages#MAX_UPLOAD_PIXELS} pixels. */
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
	 * No place for a decode got free in time, or the thread was interrupted while it waited, so core did not decode the
	 * upload.
	 */
	record Busy() implements CleanCopy {

	}

}
