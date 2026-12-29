package io.opencelium.core.setup.mongo;

import java.util.HexFormat;

public final class UriBuilder {

	/**
	 * With {@code $}, because the start reads <code>${</code> in a URI as a placeholder. Without the plus sign, which
	 * the MongoDB driver does not read as a space in a database login.
	 */
	private static final String SPECIAL_CHARACTERS = "@:/?#[]%$ ";

	private static final HexFormat HEX = HexFormat.of().withUpperCase();

	private UriBuilder() {
	}

	public static String build(String host, String port, String database, String databaseUsername,
			String databasePassword, String authSource) {
		var uri = new StringBuilder("mongodb://");
		boolean login = !databaseUsername.isEmpty();
		if (login) {
			uri.append(encoded(databaseUsername)).append(':').append(encoded(databasePassword)).append('@');
		}
		uri.append(host).append(':').append(port).append('/').append(database);
		if (login) {
			uri.append("?authSource=").append(authSource);
		}
		return uri.toString();
	}

	private static String encoded(String text) {
		var encoded = new StringBuilder();
		for (char character : text.toCharArray()) {
			if (SPECIAL_CHARACTERS.indexOf(character) >= 0) {
				encoded.append('%').append(HEX.toHexDigits((byte) character));
			}
			else {
				encoded.append(character);
			}
		}
		return encoded.toString();
	}

}
