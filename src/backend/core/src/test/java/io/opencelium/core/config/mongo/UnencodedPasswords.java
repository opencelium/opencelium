package io.opencelium.core.config.mongo;

import java.util.ArrayList;
import java.util.List;

/**
 * MongoDB URIs whose password has special characters that are not URL-encoded, in many orders. The driver splits such
 * a URI in the middle of the password, so a part of it can become a host, a database or an option.
 */
final class UnencodedPasswords {

	/** The parts of each password; none of them may show. The digits can pass as a port. */
	static final String[] PARTS = { "Zk9", "1234", "Qv7", "5678", "Wj3" };

	/** Without {@code ?appName=}: a plain {@code @} is valid in that option, so such a password is not found. */
	private static final String[] SEPARATORS = { "@", "/", "?", "#", ":", ",", "&", "=", "[", "]", " ", "%", "+", "//",
			"@/", "?x=", "?w=", "/d?x=", "?token=", "&password=", ";token=", "?tls=" };

	private static final String[] ADDRESSES = { "db.example", "db.example/oc", "db.example/oc?authSource=admin",
			"db.example?w=1" };

	private UnencodedPasswords() {
	}

	static List<String> uris(String scheme) {
		List<String> uris = new ArrayList<>();
		for (String first : new String[] { "Zk9", "1234" }) {
			for (String before : SEPARATORS) {
				for (String second : new String[] { "Qv7", "5678" }) {
					for (String after : SEPARATORS) {
						for (String address : ADDRESSES) {
							uris.add(scheme + "://oc:" + first + before + second + after + "Wj3@" + address);
						}
					}
				}
			}
		}
		return uris;
	}

}
