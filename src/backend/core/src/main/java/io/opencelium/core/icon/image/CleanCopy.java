package io.opencelium.core.icon.image;

import java.util.Objects;

public sealed interface CleanCopy {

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

	record TooLarge() implements CleanCopy {

	}

	record NotSupported() implements CleanCopy {

	}

	record Busy() implements CleanCopy {

	}

}
