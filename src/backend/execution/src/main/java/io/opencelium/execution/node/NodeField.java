package io.opencelium.execution.node;

import java.util.List;
import java.util.stream.Collectors;

import io.opencelium.execution.script.ScriptForm;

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

	/** The condition of an IF, for a script in it. */
	static final NodeField CONDITION = new NodeField("/condition", "condition");

	/** The object with the inputs of a script node. */
	static final NodeField INPUTS = new NodeField("/inputs", "inputs");

	/** The script of a script node. Its error has the path of the node, because the code is not the only cause. */
	static final NodeField SCRIPT = new NodeField("", "script");

	/** A field of a form whose name only the run knows. The name can be a credential, so the field is the body. */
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

	/** @param names the names from the body down to the field; an empty list gives the body itself */
	static NodeField bodyField(List<String> names) {
		return BODY.partAt(names);
	}

	/**
	 * @param names the names from this field down to a value in it; an empty list gives this field itself
	 * @return the place of the value. A message names the value itself only in a JSON body, in the inputs of a script and as
	 *         a script, and the full field in each other case.
	 */
	NodeField partAt(List<String> names) {
		return names.isEmpty() ? this : new NodeField(pointer + pointerOf(names), nameOfThePart(names));
	}

	private String nameOfThePart(List<String> names) {
		int script = names.indexOf(ScriptForm.KEY);
		if (script >= 0) {
			String nameOfTheScript = "script in the " + partAt(names.subList(0, script)).name;
			// An input comes after the 2 names of the script and of the object with its inputs.
			return script + 1 == names.size() ? nameOfTheScript
					: INPUTS.partAt(names.subList(script + 2, names.size())).name + " of the " + nameOfTheScript;
		}
		String part = String.join(".", names);
		if (equals(INPUTS)) {
			return "input " + part;
		}
		return equals(BODY) ? "body field " + part : name;
	}

	/**
	 * @param names the names from this field down to an expression; an empty list when the full field is the expression
	 * @return the text of the expression, because the position of an error counts in it
	 */
	NodeField expressionAt(List<String> names) {
		NodeField place = partAt(names);
		return new NodeField(place.pointer + "/" + OpenValueReader.EXPRESSION, "expression in the " + place.name);
	}

	/**
	 * @return {@code true} for a field that does not go out for {@code null}: a query parameter, a header and a field of a
	 *         form. Each value in a JSON body accepts {@code null} too.
	 */
	boolean acceptsNull() {
		return pointer.startsWith(QUERY) || isHeader() || pointer.startsWith(BODY.pointer() + "/");
	}

	boolean isHeader() {
		return pointer.startsWith(HEADER);
	}

	/** @return the JSON Pointer of the names; an empty text for none */
	static String pointerOf(List<String> names) {
		return names.stream().map(name -> "/" + escaped(name)).collect(Collectors.joining());
	}

	/** In a JSON Pointer, a slash divides 2 names, and a tilde starts an escape sequence. The tilde must come first. */
	private static String escaped(String name) {
		return name.replace("~", "~0").replace("/", "~1");
	}

}
