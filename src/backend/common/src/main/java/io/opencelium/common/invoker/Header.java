package io.opencelium.common.invoker;

public record Header(String name, Boolean required, String value) {

	@Override
	public String toString() {
		return "Header[name=" + name + ", required=" + required + ", value=" + ModelSupport.masked(value) + "]";
	}

}
