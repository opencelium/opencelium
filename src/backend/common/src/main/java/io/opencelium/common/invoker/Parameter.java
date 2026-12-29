package io.opencelium.common.invoker;

/** A parameter of a request. */
public record Parameter(String name, String in, String type, String format, Boolean required, String style,
		Boolean explode, Items items, Object value) {

	@Override
	public String toString() {
		return "Parameter[name=" + name + ", in=" + in + ", type=" + type + ", format=" + format + ", required="
				+ required + ", style=" + style + ", explode=" + explode + ", items=" + items + ", value="
				+ ModelSupport.masked(value) + "]";
	}

}
