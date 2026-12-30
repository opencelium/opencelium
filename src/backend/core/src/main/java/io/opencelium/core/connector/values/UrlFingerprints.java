package io.opencelium.core.connector.values;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.request.MarkedAddress;

/// Of the URL with its placeholders and the form of its host: an editor of the invoker can change the URL, or the text
/// of an item in it, so that it still gives the accepted address with the old value of a global variable.
final class UrlFingerprints {

	private static final Base64.Encoder FORM = Base64.getUrlEncoder().withoutPadding();

	/// No form of a host has it, so 2 different pairs of a URL and a form never give the same bytes.
	private static final byte SEPARATOR = 0;

	private UrlFingerprints() {
	}

	/// A URL without an address gets none: the owner sees nothing of it, so the owner did not accept it.
	static List<String> of(List<String> requestUrls, List<Optional<MarkedAddress>> addresses) {
		Set<String> fingerprints = new LinkedHashSet<>();
		for (int request = 0; request < requestUrls.size(); request++) {
			String requestUrl = requestUrls.get(request);
			addresses.get(request).ifPresent(address -> fingerprints.add(of(requestUrl, HostForm.of(address))));
		}
		return new ArrayList<>(fingerprints);
	}

	static String of(String requestUrl, HostForm host) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			digest.update(requestUrl.getBytes(StandardCharsets.UTF_8));
			digest.update(SEPARATOR);
			return FORM.encodeToString(digest.digest(host.text().getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Each JVM has SHA-256.", ex);
		}
	}

}
