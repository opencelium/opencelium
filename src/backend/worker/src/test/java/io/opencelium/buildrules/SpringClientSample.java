package io.opencelium.buildrules;

import org.springframework.web.client.RestClient;

/** Breaks the rule for the HTTP clients: a client of Spring. */
class SpringClientSample {

	RestClient client() {
		return RestClient.create();
	}

}
