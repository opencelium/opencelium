package io.opencelium.buildrules;

import org.springframework.http.RequestEntity;
import org.springframework.web.bind.annotation.PostMapping;

/** Breaks the rule "each request header by its name": the entity holds all headers of the request and its body. */
class RequestEntitySample {

	@PostMapping("/sample")
	void write(RequestEntity<String> request) {
	}

}
