package io.opencelium.buildrules;

import org.springframework.web.bind.annotation.GetMapping;

/** An endpoint of the workflows that waits in no line. */
class WorkflowEndpointSample {

	@GetMapping("/api/workflows/{key}/copy")
	String copy() {
		return "";
	}

}
