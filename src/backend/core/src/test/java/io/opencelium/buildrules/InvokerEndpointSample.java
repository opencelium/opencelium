package io.opencelium.buildrules;

import org.springframework.web.bind.annotation.GetMapping;

/** An endpoint of the invokers that waits in no line. */
class InvokerEndpointSample {

	@GetMapping("/api/invokers/{key}/copy")
	String copy() {
		return "";
	}

}
