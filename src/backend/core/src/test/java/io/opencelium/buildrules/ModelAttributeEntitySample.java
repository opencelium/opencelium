package io.opencelium.buildrules;

import org.springframework.http.HttpEntity;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Breaks the rule "each request header by its name": Spring calls the method before each endpoint of its class. */
class ModelAttributeEntitySample {

	@ModelAttribute
	void prepare(HttpEntity<String> request) {
	}

}
