package io.opencelium.core.auth.oidc;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;

final class OidcRequestFactory {

	private OidcRequestFactory() {
	}

	static ClientHttpRequestFactory create(Duration timeout) {
		HttpClient client = HttpClient.newBuilder()
			// The token request has the code and the client secret: a redirect could send them to another server.
			.followRedirects(HttpClient.Redirect.NEVER)
			.connectTimeout(timeout)
			.build();
		var factory = new JdkClientHttpRequestFactory(client);
		// This time runs until the caller closes the response, so it also limits a body that arrives slowly.
		factory.setReadTimeout(timeout);
		factory.enableCompression(false);
		return factory;
	}

}
