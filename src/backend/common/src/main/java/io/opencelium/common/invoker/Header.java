package io.opencelium.common.invoker;

/** A header of a request or of a response. */
public record Header(String name, Boolean required, String value) {

	@Override
	public String toString() {
		return "Header[name=" + name + ", required=" + required + ", value=" + ModelSupport.masked(value) + "]";
	}

}
