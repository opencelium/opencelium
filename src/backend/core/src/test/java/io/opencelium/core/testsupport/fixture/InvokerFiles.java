package io.opencelium.core.testsupport.fixture;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/**
 * Invoker files for the tests of the check: a complete file with 2 operations, the same file with an exact size, a
 * file with a given depth, a file with a document type definition and a file with a wrong end tag. Each file is ASCII,
 * so 1 character is 1 byte.
 */
public final class InvokerFiles {

	/** A complete invoker file in the XML form, safe and well-formed, with each part of the format once or more. */
	private static final String EXAMPLE = """
			<invoker formatVersion="1">
			  <name>Example Desk</name>
			  <config>
			    <item name="url" access="public" required="true">https://desk.example.com</item>
			    <item name="apiKey" access="protected" required="true"/>
			  </config>
			  <operations test="getTicket">
			    <operation id="getTicket" name="Get a ticket">
			      <request method="GET" url="{url}/tickets/:ticketId">
			        <params>
			          <param name="ticketId" in="path" type="integer" format="int64">1</param>
			        </params>
			        <headers>
			          <header name="X-Api-Key">{apiKey}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200">
			          <body contentType="application/json">
			            <field name="id" type="integer" format="int64"/>
			            <field name="labels" type="array"><items type="string"/></field>
			          </body>
			          <errorIf path="body.$.error" exists="true"/>
			          <errorIf contains="Invalid session"/>
			        </response>
			      </responses>
			    </operation>
			    <operation id="createTicket" name="Create a ticket">
			      <request method="POST" url="{url}/tickets">
			        <body contentType="application/json">
			          <field name="subject" type="string" required="true"/>
			          <field name="priority" type="integer">3</field>
			        </body>
			      </request>
			      <responses>
			        <response status="201"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	private static final String ROOT_END_TAG = "</invoker>";

	private InvokerFiles() {
	}

	/** A complete invoker file with 2 operations, safe and well-formed. */
	public static String example() {
		return EXAMPLE;
	}

	/**
	 * The file of {@link #example()} with spaces before the end tag of its root element, so that the file has exactly
	 * the number of bytes. The file stays safe and well-formed, and a reader that keeps only the first part of the
	 * bytes loses the end tag of the root element.
	 *
	 * @param bytes the size of the file, at least the size of the example
	 */
	public static byte[] exampleOfSize(int bytes) {
		int rootEnd = EXAMPLE.lastIndexOf(ROOT_END_TAG);
		byte[] head = EXAMPLE.substring(0, rootEnd).getBytes(StandardCharsets.US_ASCII);
		byte[] tail = EXAMPLE.substring(rootEnd).getBytes(StandardCharsets.US_ASCII);
		if (bytes < head.length + tail.length) {
			throw new IllegalArgumentException("The example has more than " + bytes + " bytes.");
		}
		byte[] file = new byte[bytes];
		System.arraycopy(head, 0, file, 0, head.length);
		Arrays.fill(file, head.length, bytes - tail.length, (byte) ' ');
		System.arraycopy(tail, 0, file, bytes - tail.length, tail.length);
		return file;
	}

	/**
	 * A safe and well-formed file whose deepest element is at the level {@code depth}. The root element
	 * {@code invoker} is at the level 1, and each element {@code a} is 1 level deeper than its parent. Each start tag
	 * is on its own line, so the start tag of the level n is on the line n.
	 *
	 * @param depth the level of the deepest element, at least 1
	 */
	public static String nested(int depth) {
		StringBuilder file = new StringBuilder("<invoker formatVersion=\"1\">\n");
		file.append("<a>\n".repeat(Math.max(0, depth - 1)));
		file.append("</a>".repeat(Math.max(0, depth - 1)));
		return file.append('\n').append(ROOT_END_TAG).append('\n').toString();
	}

	/**
	 * The element path of the element at the level in a file of {@link #nested(int)}, for example
	 * {@code /invoker/a/a} for the level 3.
	 */
	public static String nestedPath(int level) {
		return "/invoker" + "/a".repeat(Math.max(0, level - 1));
	}

	/**
	 * A file with a document type definition on the line 2, after the XML declaration. It declares an internal entity
	 * with the text, and the name of the invoker is that entity: a reader that expands the entity puts the text into
	 * the name.
	 *
	 * @param text the text of the entity, without a quotation mark, a {@code <} and a {@code &}
	 */
	public static String withInternalEntity(String text) {
		return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
				+ "<!DOCTYPE invoker [<!ENTITY desk \"" + text + "\">]>\n"
				+ "<invoker formatVersion=\"1\">\n"
				+ "  <name>&desk;</name>\n"
				+ ROOT_END_TAG + "\n";
	}

	/**
	 * A file whose element with the name opens on the line 3 and gets a wrong end tag on the line 4. The element is
	 * the innermost element that is open at the error, and the XML parser of the JDK names it in the message of the
	 * error.
	 *
	 * @param element the name of the element, an XML name
	 */
	public static String withWrongEndTag(String element) {
		return "<invoker formatVersion=\"1\">\n"
				+ "  <name>Example Desk</name>\n"
				+ "  <" + element + ">\n"
				+ "  </wrong>\n"
				+ ROOT_END_TAG + "\n";
	}

	/**
	 * A text that occurs in no other place: a test puts it into a file and looks for it in a response or a log line.
	 * It starts with a letter and has only letters and digits, so it is also an XML name and an entity text.
	 */
	public static String marker() {
		return "ocMarker" + UUID.randomUUID().toString().replace("-", "");
	}

}
