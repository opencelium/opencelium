package io.opencelium.buildrules;

import java.net.http.HttpClient;

/** Breaks the rule for the HTTP clients: a client of the JDK. */
class JdkClientSample {

	HttpClient client() {
		return HttpClient.newHttpClient();
	}

}
