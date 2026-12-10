package io.opencelium.core.testsupport.fixture;

/**
 * Small old invoker files of OpenCelium 5 for the tests of the conversion: the root element {@code invoker} has no
 * attribute {@code formatVersion}. Each file has the element {@code requiredData} with at least 1 item and an empty
 * element {@code operations}, so that its converted invoker has the mandatory elements {@code config} and
 * {@code operations} of format version 1. For a file whose converted invoker is valid, the fixture also gives the file
 * of format version 1 with equal content. Each file is ASCII, so 1 character is 1 byte.
 */
public final class LegacyInvokerFiles {

	/** The line of the element {@code icon} in {@link #invokerPart(String)}. */
	public static final int ICON_LINE = 5;

	/**
	 * The line of the element {@code icon} in the files with errors: {@link #withItemErrors(String)} and
	 * {@link #withComputedItems(String, int)}.
	 */
	public static final int ERROR_FILE_ICON_LINE = 4;

	/**
	 * An old file with each part of the invoker that a rule of the conversion names, and no operation. {@code %1$s} is
	 * the place of a text in the description, in the icon and in the default value of the item {@code url}. The lines:
	 * <ul>
	 * <li>1: the root element with the attribute {@code type}.</li>
	 * <li>2 to 6: {@code name}, {@code description}, {@code hint}, {@code icon} and {@code authType}.</li>
	 * <li>7 to 10: {@code category_tags} with 2 items on the lines 8 and 9.</li>
	 * <li>11 to 16: {@code requiredData} with the items {@code url} (public), {@code username} (public),
	 * {@code password} (protected) and {@code token} (private, with <code>{username:password}</code>) on the lines 12
	 * to 15.</li>
	 * <li>17: the empty element {@code operations}.</li>
	 * </ul>
	 */
	private static final String INVOKER_PART = """
			<invoker type="cloud">
			  <name>Legacy Desk</name>
			  <description>The service desk %1$s</description>
			  <hint>Ask the admin for an API key.</hint>
			  <icon>desk%1$s.png</icon>
			  <authType>basic</authType>
			  <category_tags>
			    <item>Service Desk</item>
			    <item>CRM</item>
			  </category_tags>
			  <requiredData>
			    <item name="url" type="string" visibility="public">https://desk.example.com/%1$s</item>
			    <item name="username" type="string" visibility="public"/>
			    <item name="password" type="string" visibility="protected"/>
			    <item name="token" type="string" visibility="private">Basic {username:password}</item>
			  </requiredData>
			  <operations/>
			</invoker>
			""";

	/** The file of format version 1 with equal content to the converted invoker of {@link #INVOKER_PART}. */
	private static final String INVOKER_PART_CONVERTED = """
			<invoker formatVersion="1">
			  <name>Legacy Desk</name>
			  <description>The service desk %1$s</description>
			  <hint>Ask the admin for an API key.</hint>
			  <tags>
			    <tag>Service Desk</tag>
			    <tag>CRM</tag>
			  </tags>
			  <config>
			    <item name="url" access="public">https://desk.example.com/%1$s</item>
			    <item name="username" access="public"/>
			    <item name="password" access="protected"/>
			    <item name="tokenBasic" access="private" encode="base64">{username}:{password}</item>
			    <item name="token" access="private">Basic {tokenBasic}</item>
			  </config>
			  <operations/>
			</invoker>
			""";

	/**
	 * An old file whose converted invoker breaks 2 rules of the check. {@code %1$s} is the place of a text in the
	 * description, in the icon and in the protected item. The lines:
	 * <ul>
	 * <li>4: the element {@code icon}, which gives the warning {@code icon-removed}.</li>
	 * <li>6: the public item {@code username}, the item 1 of the converted config.</li>
	 * <li>7: the protected item {@code password} with a default value, the item 2 of the converted config.</li>
	 * <li>8: the private item {@code token} with <code>{username:password}</code>: the items 3 ({@code tokenBasic}) and
	 * 4 of the converted config.</li>
	 * <li>9: the private item {@code secret} without a text, the item 5 of the converted config.</li>
	 * </ul>
	 */
	private static final String ITEM_ERRORS = """
			<invoker>
			  <name>Legacy Desk</name>
			  <description>The service desk %1$s</description>
			  <icon>desk%1$s.png</icon>
			  <requiredData>
			    <item name="username" type="string" visibility="public"/>
			    <item name="password" type="string" visibility="protected">%1$s</item>
			    <item name="token" type="string" visibility="private">Basic {username:password}</item>
			    <item name="secret" type="string" visibility="private"/>
			  </requiredData>
			  <operations/>
			</invoker>
			""";

	/**
	 * An old file whose private item {@code token} on the line 6 has <code>{user:pass}</code>, and the file has no item
	 * {@code user} and no item {@code pass}. In the converted config, the added computed item {@code tokenBasic} is the
	 * item 2, between the public item {@code url} and the item {@code token}, and the protected item {@code apiKey} is
	 * the item 4. {@code %1$s} is the place of a text in the description and in the default value of {@code url}.
	 */
	private static final String UNKNOWN_ITEMS = """
			<invoker>
			  <name>Legacy Desk</name>
			  <description>The service desk %1$s</description>
			  <requiredData>
			    <item name="url" type="string" visibility="public">https://desk.example.com/%1$s</item>
			    <item name="token" type="string" visibility="private">Basic {user:pass}</item>
			    <item name="apiKey" type="string" visibility="protected"/>
			  </requiredData>
			  <operations/>
			</invoker>
			""";

	private LegacyInvokerFiles() {
	}

	/**
	 * An old file with each part of the invoker that a rule of the conversion names, and no operation: the attribute
	 * {@code type} of the root element and of each item, {@code name}, {@code description}, {@code hint}, {@code icon}
	 * on the line {@value #ICON_LINE}, {@code authType}, {@code category_tags} and {@code requiredData} with a private
	 * item whose text has <code>{username:password}</code>.
	 *
	 * @param text the text in the description, in the icon and in the default value of the item {@code url}, for
	 *             example a {@link InvokerFiles#marker()}; letters and digits only
	 */
	public static String invokerPart(String text) {
		return INVOKER_PART.formatted(text);
	}

	/**
	 * The file of format version 1 with equal content to the converted invoker of {@link #invokerPart(String)}: no
	 * icon, no authentication type and no attribute {@code type}, the tags, and the config with the computed item
	 * {@code tokenBasic} before the item {@code token}.
	 *
	 * @param text the same text as for {@link #invokerPart(String)}
	 */
	public static String invokerPartConverted(String text) {
		return INVOKER_PART_CONVERTED.formatted(text);
	}

	/**
	 * An old file whose converted invoker has 2 errors: the protected item {@code password} on the line 7 has a default
	 * value, and the private item {@code secret} on the line 9 has no text. In the converted config, they are the items 2
	 * and 5, because the converter adds the computed item {@code tokenBasic} before the item {@code token}. The file
	 * has an icon on the line {@value #ERROR_FILE_ICON_LINE}.
	 *
	 * @param text the text in the description, in the icon and in the item {@code password}; letters and digits only
	 */
	public static String withItemErrors(String text) {
		return ITEM_ERRORS.formatted(text);
	}

	/**
	 * An old file whose converted invoker has 1 error, at an item that the converter adds: the private item
	 * {@code token} on the line 6 has <code>{user:pass}</code>, and the file has no item {@code user} and no item
	 * {@code pass}. So the added computed item {@code tokenBasic}, the item 2 of the converted config, names 2 items
	 * that the config does not have. The file has no part with a warning.
	 *
	 * @param text the text in the description and in the default value of the item {@code url}; letters and digits
	 *             only
	 */
	public static String withUnknownItems(String text) {
		return UNKNOWN_ITEMS.formatted(text);
	}

	/**
	 * An old file with 1 private item whose name is long and whose text has <code>{u:p}</code> many times, so each
	 * computed item has a long name and the text of the old item gets a long placeholder for each pair. The file has the
	 * public item {@code u} and the protected item {@code p} on the lines 5 and 6, and the private item on the line 7.
	 * The file has no part with a warning.
	 *
	 * @param text       the text in the description; letters and digits only
	 * @param nameLength the number of characters of the name of the private item
	 * @param pairs      the number of pairs <code>{u:p}</code> in the text of the private item
	 */
	public static String withLongItemName(String text, int nameLength, int pairs) {
		return "<invoker>\n"
				+ "  <name>Legacy Desk</name>\n"
				+ "  <description>The service desk " + text + "</description>\n"
				+ "  <requiredData>\n"
				+ "    <item name=\"u\" visibility=\"public\"/>\n"
				+ "    <item name=\"p\" visibility=\"protected\"/>\n"
				+ "    <item name=\"" + "n".repeat(nameLength) + "\" visibility=\"private\">" + "{u:p}".repeat(pairs)
				+ "</item>\n"
				+ "  </requiredData>\n"
				+ "  <operations/>\n"
				+ "</invoker>\n";
	}

	/**
	 * An old file whose converted invoker is valid and has an XML form of more than twice the size of the file: each of
	 * its private items {@code k00000}, {@code k00001} and so on has the text <code>{username:password}</code>, so it
	 * becomes 2 items. An old item has 72 bytes with its line. Its 2 converted items have 143 bytes or more without a
	 * space and a line break:
	 * <code>&lt;item name="k00000Basic" access="private" encode="base64"&gt;{username}:{password}&lt;/item&gt;</code>
	 * and <code>&lt;item name="k00000" access="private"&gt;{k00000Basic}&lt;/item&gt;</code>. The file has an icon on
	 * the line {@value #ERROR_FILE_ICON_LINE}.
	 *
	 * @param text  the text in the description and in the icon; letters and digits only
	 * @param count the number of private items, at most 100,000
	 */
	public static String withComputedItems(String text, int count) {
		StringBuilder file = new StringBuilder("<invoker>\n")
			.append("  <name>Legacy Desk</name>\n")
			.append("  <description>The service desk ").append(text).append("</description>\n")
			.append("  <icon>desk").append(text).append(".png</icon>\n")
			.append("  <requiredData>\n")
			.append("    <item name=\"username\" visibility=\"public\"/>\n")
			.append("    <item name=\"password\" visibility=\"protected\"/>\n");
		for (int i = 0; i < count; i++) {
			file.append("    <item name=\"k").append("%05d".formatted(i))
				.append("\" visibility=\"private\">{username:password}</item>\n");
		}
		return file.append("  </requiredData>\n").append("  <operations/>\n").append("</invoker>\n").toString();
	}

}
