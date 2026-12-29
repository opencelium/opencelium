package io.opencelium.common.invoker;

/** An item of the config: a text value of a connector. */
public record ConfigItem(String name, String access, Boolean required, String encode, Object lifetime,
		String value) {

	@Override
	public String toString() {
		return "ConfigItem[name=" + name + ", access=" + access + ", required=" + required + ", encode=" + encode
				+ ", lifetime=" + ModelSupport.masked(lifetime) + ", value=" + ModelSupport.masked(value) + "]";
	}

}
