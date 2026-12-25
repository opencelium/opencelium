package io.opencelium.core.config.mongo;

import java.util.List;

/**
 * MongoDB URIs whose {@code @} between the login and the host is missing or URL-encoded too. The driver then reads a
 * part of the login as a host, a port or a database.
 */
final class LoginsWithoutAtSign {

	/** The parts of the passwords; none of them may show. */
	static final String[] PARTS = { "s3", "cret", "1234" };

	static final List<String> URIS = List.of(
			// The "@" is missing.
			"mongodb://oc:s3cret/oc", "mongodb://oc:s3cret", "mongodb://oc:s3cret?w=1", "mongodb://oc:s3/cret/oc",
			"mongodb://oc:s3cret,1234/oc", "mongodb://oc:1234/s3cret/oc", "mongodb://oc%3As3cret/oc",
			"mongodb://[oc:s3cret]/oc", "mongodb+srv://oc:1234/oc",
			// The "@" is encoded.
			"mongodb://oc:s3cret%40db.example/oc", "mongodb://oc:1234%40s3cret%40db.example:27017/oc",
			"mongodb://oc%3As3cret%40db.example/oc", "mongodb://oc%253As3cret%2540db.example/oc",
			"mongodb://oc:s3cret%40a.example:27017,b.example:27018/oc?cret=1",
			"mongodb+srv://oc:s3cret%40db.example/oc", "mongodb:///oc:s3cret%40db.example/oc",
			// The "@" is encoded, and the one of the password is not.
			"mongodb://oc:pa@s3cret%40db.example/oc", "mongodb://oc:pa@s3:cret%40db.example/oc",
			"mongodb://oc:pa@s3/cret%40db.example/oc", "mongodb+srv://oc:pa@s3cret%40db.example/oc");

	private LoginsWithoutAtSign() {
	}

}
