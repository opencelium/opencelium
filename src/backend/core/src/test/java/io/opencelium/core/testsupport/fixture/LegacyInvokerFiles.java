package io.opencelium.core.testsupport.fixture;

/**
 * Small old invoker files of OpenCelium 5 for the tests of the conversion: the root element {@code invoker} has no
 * attribute {@code formatVersion}. Each file has the element {@code requiredData} with at least 1 item and the element
 * {@code operations}, empty or with old operations, so that its converted invoker has the mandatory elements
 * {@code config} and {@code operations} of format version 1. An old operation has a request with a method and an
 * endpoint, and a response with a {@code success} and a {@code fail}. Only the files that name it have a header, a body
 * or a {@code success} and a {@code fail} with the same status. For a file whose converted invoker is valid, the
 * fixture also gives the file of format version 1 with equal content. Each file is ASCII, so 1 character is 1 byte.
 */
public final class LegacyInvokerFiles {

	/** The line of the element {@code icon} in {@link #invokerPart(String)}. */
	public static final int ICON_LINE = 5;

	/** The line of the old test operation {@code login}, the operation 1, in {@link #withLoginStep(String)}. */
	public static final int LOGIN_LINE = 9;

	/** The line of the old endpoint of the test operation in {@link #withTestOperationPathParameter(String)}. */
	public static final int TEST_ENDPOINT_LINE = 11;

	/**
	 * The line of the element {@code icon} in the files with errors: {@link #withItemErrors(String)} and
	 * {@link #withComputedItems(String, int)}.
	 */
	public static final int ERROR_FILE_ICON_LINE = 4;

	/**
	 * The level of the old array field in {@link #withDeepArray(String)}: 64, the deepest level that the XML reader of
	 * the check accepts. The root element is at the level 1.
	 */
	public static final int DEEP_ARRAY_LEVEL = 64;

	/** The line of the old array field in {@link #withDeepArray(String)}. */
	public static final int DEEP_ARRAY_LINE = 73;

	/** The level of the body of the old {@code success} in {@link #withDeepArray(String)}. */
	private static final int DEEP_BODY_LEVEL = 6;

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

	/**
	 * An old file whose test operation {@code login} gives the value of the private item {@code token} with
	 * <code>%{login.body.token}</code>, so {@code login} becomes an authentication step. {@code %1$s} is the place of a
	 * text in the description and in the endpoint of {@code GetVM}, and {@code %%} is 1 percent sign of the file. The
	 * lines:
	 * <ul>
	 * <li>5 and 6: the public item {@code url} and the private item {@code token}.</li>
	 * <li>9 to 18: the operation 1, {@code login} with {@code type="test"}: POST <code>{url}/api/session</code>.</li>
	 * <li>19 to 28: the operation 2, {@code GetVM}: GET <code>{url}/api/vcenter/vm?tag=</code> and the text, so its
	 * only parameter is the query parameter {@code tag}, with the text as its default value.</li>
	 * </ul>
	 */
	private static final String LOGIN_STEP = """
			<invoker>
			  <name>Legacy Session Desk</name>
			  <description>The session desk %1$s</description>
			  <requiredData>
			    <item name="url" type="string" visibility="public"/>
			    <item name="token" type="string" visibility="private">%%{login.body.token}</item>
			  </requiredData>
			  <operations>
			    <operation name="login" type="test">
			      <request>
			        <method>POST</method>
			        <endpoint>{url}/api/session</endpoint>
			      </request>
			      <response>
			        <success status="200"/>
			        <fail status="401"/>
			      </response>
			    </operation>
			    <operation name="GetVM" type="">
			      <request>
			        <method>GET</method>
			        <endpoint>{url}/api/vcenter/vm?tag=%1$s</endpoint>
			      </request>
			      <response>
			        <success status="200"/>
			        <fail status="401"/>
			      </response>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * The file of format version 1 with equal content to the converted invoker of {@link #LOGIN_STEP}: {@code login}
	 * is an authentication step with its name, the item {@code token} is a step item, and {@code GetVM} is the test
	 * operation, with the query parameter {@code tag} whose default value is the text.
	 */
	private static final String LOGIN_STEP_CONVERTED = """
			<invoker formatVersion="1">
			  <name>Legacy Session Desk</name>
			  <description>The session desk %1$s</description>
			  <config>
			    <item name="url" access="public"/>
			    <item name="token" access="private">{#login.body.$.token}</item>
			  </config>
			  <authentication>
			    <operation id="login" name="login">
			      <request method="POST" url="{url}/api/session"/>
			      <responses>
			        <response status="200"/>
			        <response status="401"/>
			      </responses>
			    </operation>
			  </authentication>
			  <operations test="GetVM">
			    <operation id="GetVM" name="GetVM">
			      <request method="GET" url="{url}/api/vcenter/vm">
			        <params>
			          <param name="tag" in="query">%1$s</param>
			        </params>
			      </request>
			      <responses>
			        <response status="200"/>
			        <response status="401"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * An old file whose only operation {@code GetVMDetails} on the line 8 has {@code type="test"} and the endpoint
	 * <code>{url}/api/</code>, the text and <code>/vm/{VM}</code> on the line {@value #TEST_ENDPOINT_LINE}. The file
	 * has no item {@code VM}, so {@code VM} becomes the only parameter, a path parameter without a default value, and
	 * the converted test operation cannot run without input. {@code %1$s} is the place of a text in the description
	 * and in a path segment of the endpoint, so the text adds no parameter.
	 */
	private static final String TEST_OPERATION_PATH_PARAMETER = """
			<invoker>
			  <name>Legacy VM Desk</name>
			  <description>The VM desk %1$s</description>
			  <requiredData>
			    <item name="url" type="string" visibility="public"/>
			  </requiredData>
			  <operations>
			    <operation name="GetVMDetails" type="test">
			      <request>
			        <method>GET</method>
			        <endpoint>{url}/api/%1$s/vm/{VM}</endpoint>
			      </request>
			      <response>
			        <success status="200"/>
			        <fail status="404"/>
			      </response>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * An old file with 1 JSON-RPC operation whose {@code success} and {@code fail} have the status 200. Only the
	 * {@code fail} body has the field {@code error}, and the child fields of {@code error} are in no other body. Each
	 * {@code success}, {@code fail} and request has the header item {@code Content-Type}, and each body the format
	 * {@code json}. {@code %1$s} is the place of a text in the description and in the default value of the field
	 * {@code id} of the request.
	 */
	private static final String SAME_STATUS = """
			<invoker>
			  <name>Legacy RPC Desk</name>
			  <description>The RPC desk %1$s</description>
			  <requiredData>
			    <item name="url" type="string" visibility="public"/>
			  </requiredData>
			  <operations>
			    <operation name="ReadObjects" type="">
			      <request>
			        <method>POST</method>
			        <endpoint>{url}/api/jsonrpc</endpoint>
			        <header>
			          <item name="Content-Type" type="string">application/json</item>
			        </header>
			        <body data="raw" format="json" type="object">
			          <field name="jsonrpc" type="string">2.0</field>
			          <field name="method" type="string">cmdb.objects.read</field>
			          <field name="id" type="string">%1$s</field>
			        </body>
			      </request>
			      <response>
			        <success status="200">
			          <header>
			            <item name="Content-Type" type="string">application/json</item>
			          </header>
			          <body data="raw" format="json" type="object">
			            <field name="id" required="true" type="number"/>
			            <field name="jsonrpc" required="true" type="string"/>
			            <field name="result" type="array">
			              <field name="title" type="string"/>
			            </field>
			          </body>
			        </success>
			        <fail status="200">
			          <header>
			            <item name="Content-Type" type="string">application/json</item>
			          </header>
			          <body data="raw" format="json" type="object">
			            <field name="id" required="true" type="number"/>
			            <field name="jsonrpc" required="true" type="string"/>
			            <field name="error" type="object">
			              <field name="code" type="number"/>
			              <field name="message" type="string"/>
			            </field>
			          </body>
			        </fail>
			      </response>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * The file of format version 1 with equal content to the converted invoker of {@link #SAME_STATUS}: no header, the
	 * bodies with the media type {@code application/json}, the items of the array {@code result}, and 1 response with
	 * the {@code success} body and 1 error condition for the field {@code error}.
	 */
	private static final String SAME_STATUS_CONVERTED = """
			<invoker formatVersion="1">
			  <name>Legacy RPC Desk</name>
			  <description>The RPC desk %1$s</description>
			  <config>
			    <item name="url" access="public"/>
			  </config>
			  <operations>
			    <operation id="ReadObjects" name="ReadObjects">
			      <request method="POST" url="{url}/api/jsonrpc">
			        <body contentType="application/json" type="object">
			          <field name="jsonrpc" type="string">2.0</field>
			          <field name="method" type="string">cmdb.objects.read</field>
			          <field name="id" type="string">%1$s</field>
			        </body>
			      </request>
			      <responses>
			        <response status="200">
			          <body contentType="application/json" type="object">
			            <field name="id" type="number" required="true"/>
			            <field name="jsonrpc" type="string" required="true"/>
			            <field name="result" type="array">
			              <items type="object">
			                <field name="title" type="string"/>
			              </items>
			            </field>
			          </body>
			          <errorIf path="body.$.error" exists="true"/>
			        </response>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	private LegacyInvokerFiles() {
	}

	/**
	 * An old file whose {@code success} and {@code fail} of 1 operation have the status 200, and only the {@code fail}
	 * body has the field {@code error}. The file has no part with a warning.
	 *
	 * @param text the text in the description and in the default value of the field {@code id} of the request, for
	 *             example a {@link InvokerFiles#marker()}; letters and digits only
	 */
	public static String withSameStatus(String text) {
		return SAME_STATUS.formatted(text);
	}

	/**
	 * The file of format version 1 with equal content to the converted invoker of {@link #withSameStatus(String)}: 1
	 * response with the status 200, the {@code success} body and the error condition
	 * {@code <errorIf path="body.$.error" exists="true"/>}.
	 *
	 * @param text the same text as for {@link #withSameStatus(String)}
	 */
	public static String withSameStatusConverted(String text) {
		return SAME_STATUS_CONVERTED.formatted(text);
	}

	/**
	 * An old file whose only operation has, in the body of its {@code success}, the array field {@code units} with a text
	 * of parts of 1 letter between commas: <code>a,a,a</code> and so on. The text has 2 bytes for each part but the
	 * last. Each part becomes an indexed field of the converted invoker, which has more than 30 bytes in the XML form.
	 * The rest of the file has less than 1,000 bytes. The file has no part with a warning.
	 *
	 * @param text  the text in the description, for example a {@link InvokerFiles#marker()}; letters and digits only
	 * @param parts the number of parts of the text of the array field, at least 1
	 */
	public static String withArrayText(String text, int parts) {
		return "<invoker>\n"
				+ "  <name>Legacy Unit Desk</name>\n"
				+ "  <description>The unit desk " + text + "</description>\n"
				+ "  <requiredData>\n"
				+ "    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n"
				+ "  </requiredData>\n"
				+ "  <operations>\n"
				+ "    <operation name=\"GetUnits\" type=\"\">\n"
				+ "      <request>\n"
				+ "        <method>GET</method>\n"
				+ "        <endpoint>{url}/api/units</endpoint>\n"
				+ "      </request>\n"
				+ "      <response>\n"
				+ "        <success status=\"200\">\n"
				+ "          <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "            <field name=\"units\" type=\"array\">" + "a,".repeat(parts - 1) + "a</field>\n"
				+ "          </body>\n"
				+ "        </success>\n"
				+ "        <fail status=\"404\"/>\n"
				+ "      </response>\n"
				+ "    </operation>\n"
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

	/**
	 * An old file whose only operation has a {@code success} and a {@code fail} with the status 200. The body of the
	 * {@code success} has 1 object field {@code x} with the child fields {@code c0}, {@code c1} and so on, without a
	 * type. The body of the {@code fail} has object fields that all have the name {@code x} and no child field. So each
	 * field of the {@code fail} body is in the {@code success} body too. Each field is on its own line, and the
	 * {@code fail} starts on the line 20 plus the number of child fields of {@code x}. The file has no other part with a
	 * warning.
	 *
	 * @param text            the text in the description, for example a {@link InvokerFiles#marker()}; letters and
	 *                        digits only
	 * @param successChildren the number of child fields of {@code x} in the {@code success} body
	 * @param failObjects     the number of fields {@code x} in the {@code fail} body
	 */
	public static String withWideSameStatus(String text, int successChildren, int failObjects) {
		StringBuilder file = sameStatusStart("Legacy Wide Desk", text)
			.append("          <body data=\"raw\" format=\"json\" type=\"object\">\n")
			.append("            <field name=\"x\" type=\"object\">\n");
		for (int i = 0; i < successChildren; i++) {
			file.append("<field name=\"c").append(i).append("\"/>\n");
		}
		file.append("            </field>\n")
			.append("          </body>\n")
			.append("        </success>\n")
			.append("        <fail status=\"200\">\n")
			.append("          <body data=\"raw\" format=\"json\" type=\"object\">\n");
		for (int i = 0; i < failObjects; i++) {
			file.append("<field name=\"x\" type=\"object\"/>\n");
		}
		return sameStatusEnd(file.append("          </body>\n").append("        </fail>\n"));
	}

	/**
	 * An old file whose only operation has a {@code success} and a {@code fail} with the status 200 and the same body:
	 * 1 object field on each level from 7 to 63, each with the long name, and on the level
	 * {@value #DEEP_ARRAY_LEVEL}, the deepest level that the XML reader accepts, the fields {@code l0}, {@code l1} and so
	 * on, without a type. So each field of the {@code fail} body is in the {@code success} body too. Each field is on its
	 * own line. The file has no other part with a warning.
	 *
	 * @param text       the text in the description, for example a {@link InvokerFiles#marker()}; letters and digits
	 *                   only
	 * @param nameLength the number of characters of the name of each object field, which is only the letter {@code n}
	 * @param leaves     the number of fields on the deepest level of each body
	 */
	public static String withDeepSameStatus(String text, int nameLength, int leaves) {
		StringBuilder file = sameStatusStart("Legacy Chain Desk", text);
		deepBody(file, nameLength, leaves);
		file.append("        </success>\n").append("        <fail status=\"200\">\n");
		deepBody(file, nameLength, leaves);
		return sameStatusEnd(file.append("        </fail>\n"));
	}

	/** Appends the lines 1 to 14 of an old file whose only operation has a {@code success} with the status 200. */
	private static StringBuilder sameStatusStart(String name, String text) {
		return new StringBuilder("<invoker>\n")
			.append("  <name>").append(name).append("</name>\n")
			.append("  <description>The desk ").append(text).append("</description>\n")
			.append("  <requiredData>\n")
			.append("    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n")
			.append("  </requiredData>\n")
			.append("  <operations>\n")
			.append("    <operation name=\"GetData\" type=\"\">\n")
			.append("      <request>\n")
			.append("        <method>GET</method>\n")
			.append("        <endpoint>{url}/api/data</endpoint>\n")
			.append("      </request>\n")
			.append("      <response>\n")
			.append("        <success status=\"200\">\n");
	}

	/** @return the file with the end of the response, of the operation and of the invoker */
	private static String sameStatusEnd(StringBuilder file) {
		return file.append("      </response>\n")
			.append("    </operation>\n")
			.append("  </operations>\n")
			.append("</invoker>\n")
			.toString();
	}

	/** Appends the body of {@link #withDeepSameStatus(String, int, int)}, which starts on the level 6. */
	private static void deepBody(StringBuilder file, int nameLength, int leaves) {
		String name = "n".repeat(nameLength);
		file.append("          <body data=\"raw\" format=\"json\" type=\"object\">\n");
		for (int level = DEEP_BODY_LEVEL + 1; level < DEEP_ARRAY_LEVEL; level++) {
			file.append("<field name=\"").append(name).append("\" type=\"object\">\n");
		}
		for (int i = 0; i < leaves; i++) {
			file.append("<field name=\"l").append(i).append("\"/>\n");
		}
		for (int level = DEEP_BODY_LEVEL + 1; level < DEEP_ARRAY_LEVEL; level++) {
			file.append("</field>\n");
		}
		file.append("          </body>\n");
	}

	/**
	 * An old file whose deepest element is the array field {@code leaves} without a child field and without a text, on
	 * the line {@value #DEEP_ARRAY_LINE} at the level {@value #DEEP_ARRAY_LEVEL}: the deepest level that the XML reader
	 * accepts. The array is in the body of the {@code success} of the only operation, on the level
	 * {@value #DEEP_BODY_LEVEL}, below 1 object field on each level from 7 to 63, each on its own line from the line 16.
	 * The converted array field gets its {@code items} 1 level deeper, so the converted invoker is deeper than the
	 * limit. The {@code fail} has another status and no body. The file has no part with a warning.
	 *
	 * @param text the text in the description, for example a {@link InvokerFiles#marker()}; letters and digits only
	 */
	public static String withDeepArray(String text) {
		StringBuilder file = new StringBuilder("<invoker>\n")
			.append("  <name>Legacy Tree Desk</name>\n")
			.append("  <description>The tree desk ").append(text).append("</description>\n")
			.append("  <requiredData>\n")
			.append("    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n")
			.append("  </requiredData>\n")
			.append("  <operations>\n")
			.append("    <operation name=\"GetTree\" type=\"\">\n")
			.append("      <request>\n")
			.append("        <method>GET</method>\n")
			.append("        <endpoint>{url}/api/tree</endpoint>\n")
			.append("      </request>\n")
			.append("      <response>\n")
			.append("        <success status=\"200\">\n")
			.append("          <body data=\"raw\" format=\"json\" type=\"object\">\n");
		for (int level = DEEP_BODY_LEVEL + 1; level < DEEP_ARRAY_LEVEL; level++) {
			file.append("<field name=\"level").append(level).append("\" type=\"object\">\n");
		}
		file.append("<field name=\"leaves\" type=\"array\"/>\n");
		for (int level = DEEP_BODY_LEVEL + 1; level < DEEP_ARRAY_LEVEL; level++) {
			file.append("</field>\n");
		}
		return file.append("          </body>\n")
			.append("        </success>\n")
			.append("        <fail status=\"404\"/>\n")
			.append("      </response>\n")
			.append("    </operation>\n")
			.append("  </operations>\n")
			.append("</invoker>\n")
			.toString();
	}

	/**
	 * An old file whose test operation {@code login}, the operation 1 on the line {@value #LOGIN_LINE}, becomes an
	 * authentication step: the private item {@code token} has <code>%{login.body.token}</code>. The operation 2,
	 * {@code GetVM}, has only the query parameter {@code tag}, which is not required, so a connector test can execute
	 * it.
	 *
	 * @param text the text in the description and the value of the query pair {@code tag} of the endpoint of
	 *             {@code GetVM}, for example a {@link InvokerFiles#marker()}; letters and digits only, at least 1
	 */
	public static String withLoginStep(String text) {
		return LOGIN_STEP.formatted(text);
	}

	/**
	 * The file of format version 1 with equal content to the converted invoker of {@link #withLoginStep(String)}: the
	 * authentication step {@code login}, the step item {@code token} with <code>{#login.body.$.token}</code>, and the
	 * test operation {@code GetVM} with the query parameter {@code tag}, whose default value is the text.
	 *
	 * @param text the same text as for {@link #withLoginStep(String)}
	 */
	public static String withLoginStepConverted(String text) {
		return LOGIN_STEP_CONVERTED.formatted(text);
	}

	/**
	 * An old file whose converted invoker has 1 error: the test operation {@code GetVMDetails} has the path parameter
	 * {@code VM} without a default value, from <code>{VM}</code> in its endpoint on the line
	 * {@value #TEST_ENDPOINT_LINE}. The file has no part with a warning.
	 *
	 * @param text the text in the description and in a path segment of the endpoint; letters and digits only, at
	 *             least 1
	 */
	public static String withTestOperationPathParameter(String text) {
		return TEST_OPERATION_PATH_PARAMETER.formatted(text);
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
