package io.opencelium.common.invoker;

/**
 * An item of the config: a text value of a connector.
 *
 * @param name     the name of the item
 * @param access   {@code public}, {@code protected} or {@code private}
 * @param required {@code true} when the connector needs a value
 * @param encode   the encoding of the value of a computed item: {@code base64}
 * @param lifetime the number of seconds that the value of a step item stays valid: an {@link Integer} for a whole
 *                 number, else the {@link String} of the file, for example a step reference; the text of the record
 *                 shows no content of it
 * @param value    the text of the item: the default value of a public item, or the rule for the value of a private
 *                 item; the text of the record shows no content of it
 */
public record ConfigItem(String name, String access, Boolean required, String encode, Object lifetime,
		String value) {

	@Override
	public String toString() {
		return "ConfigItem[name=" + name + ", access=" + access + ", required=" + required + ", encode=" + encode
				+ ", lifetime=" + ModelSupport.masked(lifetime) + ", value=" + ModelSupport.masked(value) + "]";
	}

}
