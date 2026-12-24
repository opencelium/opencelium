package io.opencelium.execution.node;

/**
 * A field of a node that can be incorrect.
 *
 * @param pointer the JSON Pointer of the field in the node, for example {@code /request/header/X-Team}
 * @param name    the name of the field in a message, for example {@code header X-Team}
 */
record NodeField(String pointer, String name) {

	static final NodeField CONNECTOR = new NodeField("/connector", "connector");

	static final NodeField METHOD = new NodeField("/method", "method");

	static final NodeField URL = new NodeField("/url", "URL");

	static final NodeField CONTENT_TYPE = new NodeField("/contentType", "field contentType");

	static final NodeField BODY = new NodeField("/request/body", "body");

	static NodeField pathParameter(String name) {
		return new NodeField("/request/path/" + escaped(name), "path parameter " + name);
	}

	static NodeField queryParameter(String name) {
		return new NodeField("/request/query/" + escaped(name), "query parameter " + name);
	}

	static NodeField header(String name) {
		return new NodeField("/request/header/" + escaped(name), "header " + name);
	}

	static NodeField formField(String name) {
		return new NodeField(BODY.pointer() + "/" + escaped(name), "form field " + name);
	}

	/** In a JSON Pointer, a slash divides 2 names, and a tilde starts an escape sequence. The tilde must come first. */
	private static String escaped(String name) {
		return name.replace("~", "~0").replace("/", "~1");
	}

}
