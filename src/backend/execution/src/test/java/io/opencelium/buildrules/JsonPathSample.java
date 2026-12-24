package io.opencelium.buildrules;

import com.jayway.jsonpath.JsonPath;

/** Breaks the rule "Jayway JsonPath only in execution.path": a second reader of a path. */
class JsonPathSample {

	Object read(String json, String path) {
		return JsonPath.read(json, path);
	}

}
