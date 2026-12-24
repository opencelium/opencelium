package io.opencelium.buildrules;

import org.apache.hc.client5.http.classic.HttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;

/** Breaks the rule for the HTTP clients: a client of Apache outside the package of the request client. */
class ApacheClientSample {

	HttpClient client() {
		return HttpClients.createDefault();
	}

}
