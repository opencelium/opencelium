package io.opencelium.common.invoker;

/**
 * An item of the config: a text value of a connector.
 *
 * @param name     the name of the item
 * @param access   {@code public}, {@code protected} or {@code private}
 * @param required {@code true} when the connector needs a value
 * @param value    the default value, the text of the item; the text of the record shows no content of it
 */
public record ConfigItem(String name, String access, Boolean required, String value) {

	@Override
	public String toString() {
		return "ConfigItem[name=" + name + ", access=" + access + ", required=" + required + ", value="
				+ ModelSupport.masked(value) + "]";
	}

}
