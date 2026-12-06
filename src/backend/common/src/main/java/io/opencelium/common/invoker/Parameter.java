package io.opencelium.common.invoker;

/**
 * A parameter of a request.
 *
 * @param name     the name of the parameter
 * @param in       the place of the parameter: {@code path} or {@code query}
 * @param type     the name of the type
 * @param format   the name of the format of the type
 * @param required {@code true} when the request needs the parameter
 * @param style    the style of an array parameter
 * @param explode  {@code true} when an array parameter has 1 pair for each element
 * @param items    the shape of each element of an array parameter
 * @param value    the default value in the JSON type of the type: a decimal, a boolean or a text; the text of the
 *                 record shows no content of it
 */
public record Parameter(String name, String in, String type, String format, Boolean required, String style,
		Boolean explode, Items items, Object value) {

	@Override
	public String toString() {
		return "Parameter[name=" + name + ", in=" + in + ", type=" + type + ", format=" + format + ", required="
				+ required + ", style=" + style + ", explode=" + explode + ", items=" + items + ", value="
				+ ModelSupport.masked(value) + "]";
	}

}
