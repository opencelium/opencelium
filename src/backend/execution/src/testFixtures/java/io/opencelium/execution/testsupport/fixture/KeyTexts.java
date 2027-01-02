package io.opencelium.execution.testsupport.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import io.opencelium.common.transport.WorkerPublicKeys;

/// The keys in the key file of a worker, without a look at the form of the file.
public final class KeyTexts {

	/// A key of 32 bytes has 43 characters or more in Base64, and 64 in the hexadecimal form.
	private static final Pattern KEY = Pattern.compile("[A-Za-z0-9+/_-]{40,}");

	/// An error can show a part of a key only. Shorter parts also occur in other texts: the keys of 1 algorithm have the same
	/// first bytes, also in the public form.
	private static final int LENGTH_OF_A_PART = 16;

	private KeyTexts() {
	}

	public static List<String> in(Path file) {
		try {
			return KEY.matcher(Files.readString(file, StandardCharsets.ISO_8859_1))
				.results()
				.map(MatchResult::group)
				.toList();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public static List<String> ofThePrivateKeysIn(Path file, WorkerPublicKeys publicKeys) {
		String encryptionKey = Base64.getEncoder().encodeToString(publicKeys.encryptionKey());
		String signatureKey = Base64.getEncoder().encodeToString(publicKeys.signatureKey());
		return in(file).stream().filter(key -> !encryptionKey.contains(key) && !signatureKey.contains(key)).toList();
	}

	public static boolean hasAPartOf(String key, String text) {
		return IntStream.rangeClosed(0, key.length() - LENGTH_OF_A_PART)
			.anyMatch(start -> text.contains(key.substring(start, start + LENGTH_OF_A_PART)));
	}

}
