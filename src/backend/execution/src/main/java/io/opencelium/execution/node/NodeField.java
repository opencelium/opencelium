package io.opencelium.execution.node;

import java.util.List;
import java.util.stream.Collectors;

import io.opencelium.execution.script.ScriptForm;

record NodeField(String pointer, String name) {

	static final NodeField CONNECTOR = new NodeField("/connector", "connector");

	static final NodeField METHOD = new NodeField("/method", "method");

	static final NodeField URL = new NodeField("/url", "URL");

	static final NodeField CONTENT_TYPE = new NodeField("/contentType", "field contentType");

	static final NodeField BODY = new NodeField("/request/body", "body");

	static final NodeField SPLIT = new NodeField("/split", "field split");

	static final NodeField SPLIT_LIST = new NodeField("/split/list", "field split.list");

	static final NodeField CONDITION = new NodeField("/condition", "condition");

	static final NodeField ITEMS = new NodeField("/items", "field items");

	static final NodeField INPUTS = new NodeField("/inputs", "inputs");

	/** Its error has the path of the node, because the code is not the only possible cause. */
	static final NodeField SCRIPT = new NodeField("", "script");

	/**
	 * Only the run knows the name of this field, and the name can be a credential. So the error shows only the body.
	 */
	static final NodeField FORM_FIELD_OF_THE_RUN = new NodeField(BODY.pointer(), "form field in the body");

	private static final String QUERY = "/request/query/";

	private static final String HEADER = "/request/header/";

	static NodeField pathParameter(String name) {
		return new NodeField("/request/path/" + escaped(name), "path parameter " + name);
	}

	static NodeField queryParameter(String name) {
		return new NodeField(QUERY + escaped(name), "query parameter " + name);
	}

	static NodeField header(String name) {
		return new NodeField(HEADER + escaped(name), "header " + name);
	}

	static NodeField formField(String name) {
		return new NodeField(BODY.pointer() + "/" + escaped(name), "form field " + name);
	}

	static NodeField bodyField(List<String> names) {
		return BODY.partAt(names);
	}

	NodeField partAt(List<String> names) {
		return names.isEmpty() ? this : new NodeField(pointer + pointerOf(names), nameOfThePart(names));
	}

	private String nameOfThePart(List<String> names) {
		int script = names.indexOf(ScriptForm.KEY);
		if (script >= 0) {
			String nameOfTheScript = "script in the " + partAt(names.subList(0, script)).name;
			return script + 1 == names.size() ? nameOfTheScript
					: INPUTS.partAt(names.subList(script + 2, names.size())).name + " of the " + nameOfTheScript;
		}
		String part = String.join(".", names);
		if (equals(INPUTS)) {
			return "input " + part;
		}
		return equals(BODY) ? "body field " + part : name;
	}

	NodeField expressionAt(List<String> names) {
		NodeField place = partAt(names);
		return new NodeField(place.pointer + "/" + OpenValueReader.EXPRESSION, "expression in the " + place.name);
	}

	boolean acceptsNull() {
		return pointer.startsWith(QUERY) || isHeader() || pointer.startsWith(BODY.pointer() + "/");
	}

	boolean isHeader() {
		return pointer.startsWith(HEADER);
	}

	static String pointerOf(List<String> names) {
		return names.stream().map(name -> "/" + escaped(name)).collect(Collectors.joining());
	}

	private static String escaped(String name) {
		// The tilde comes first, because the escape of a slash has a tilde too.
		return name.replace("~", "~0").replace("/", "~1");
	}

}
