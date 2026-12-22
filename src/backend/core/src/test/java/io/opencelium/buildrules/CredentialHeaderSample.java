package io.opencelium.buildrules;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

/** Breaks the rule "each request header by its name": the header holds a credential. A header name has no case. */
class CredentialHeaderSample {

	@GetMapping("/sample")
	void read(@RequestHeader("authorization") String credential) {
	}

}
