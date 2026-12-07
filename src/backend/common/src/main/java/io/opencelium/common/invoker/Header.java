package io.opencelium.common.invoker;

/**
 * A header of a request or of a response.
 *
 * @param name     the name of the header, not case-sensitive
 * @param required {@code true} when the workflow must give the value
 * @param value    the value with placeholders; the text of the record shows no content of it
 */
public record Header(String name, Boolean required, String value) {

	@Override
	public String toString() {
		return "Header[name=" + name + ", required=" + required + ", value=" + ModelSupport.masked(value) + "]";
	}

}
