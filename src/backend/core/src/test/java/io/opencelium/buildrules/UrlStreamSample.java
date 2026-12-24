package io.opencelium.buildrules;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;

/** Breaks the rule for the HTTP clients: a URL opens a connection without a client. */
class UrlStreamSample {

	InputStream read(URI address) throws IOException {
		return address.toURL().openStream();
	}

}
