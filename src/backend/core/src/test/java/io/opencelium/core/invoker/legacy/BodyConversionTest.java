package io.opencelium.core.invoker.legacy;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.sun.management.ThreadMXBean;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.LegacyInvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The converter makes the headers, the bodies and the responses of an operation of format version 1 from the parts of
 * an old operation:
 * <ul>
 * <li>The old element {@code header} of a request or of a response becomes {@code headers}, with 1 {@code header} for
 * each {@code item} in the order of the file, with its name and its text and without its attribute {@code type}. An old
 * {@code header} without an item gives no {@code headers}. The item {@code Content-Type}, with its name in any case,
 * gives the media type {@code contentType} of the body, and it is no header of the converted request or response.</li>
 * <li>When that item has no text, or without that item, the attribute {@code format} of the old body gives the media
 * type: {@code json}, {@code xml}, {@code text} and {@code x-www-form-urlencoded} give {@code application/json},
 * {@code application/xml}, {@code text/plain} and {@code application/x-www-form-urlencoded}, and a body without
 * {@code format} gets {@code application/json}. The attributes {@code format} and {@code data} go away, and the type
 * {@code object} or {@code array} of the body stays. A text body has no type. {@code data="graphql"} gives
 * {@code graphql="true"} to a request body, and a response body is no GraphQL body. The field {@code query} of the
 * type {@code object} of a GraphQL request body loses its type, without a warning, and another field keeps it.</li>
 * <li>A body with a text or binary media type, for example {@code text/plain}, {@code text/html} or
 * {@code application/octet-stream}, loses its fields, with 1 warning {@code body-fields-removed} at the old
 * {@code body}. The removed fields give no warning of their own.</li>
 * <li>An old request or response body without a field and without a text gives no body. The header item
 * {@code Content-Type} of a request without a body, also of a request without an old body, goes away with the warning
 * {@code content-type-header-removed}.</li>
 * <li>A field keeps its name, its type, {@code required}, {@code nullable} and its default value. A field with child
 * fields has the type {@code object}, without a warning. A type that the invoker format does not have goes away, with
 * the warning {@code field-type-removed}, also from a field with child fields, which then has the type
 * {@code object}.</li>
 * <li>Of the fields with 1 name in 1 parent, the last one stays with its child fields, and each field before it goes
 * away with the warning {@code duplicate-field-removed}. Fields with 1 name in different parents stay. A child element
 * of a field that is not a field goes away with the warning {@code field-part-removed}, and the fields in it go away
 * with it, without a warning of their own.</li>
 * <li>The child fields of an array field or of an array body go into its {@code items} of the type {@code object}, and
 * an array without child fields and without a text gets {@code items} without a type. The text of an array field gives
 * 1 indexed field of the type {@code string} for each part between commas, with its spaces. Each indexed field counts
 * against the size limit of the conversion.</li>
 * <li>In an XML body, the child fields of {@code __oc__attributes} become the attributes {@code @name} of its parent
 * element, at its place, and {@code __oc__value} becomes {@code #text}, each with its type and its text. So a namespace
 * {@code xmlns:p} becomes the attribute {@code @xmlns:p}. In another body, these names stay as they are.</li>
 * <li>Each opening brace that does not start the placeholder of an item becomes <code>\{</code> in a header value and
 * in a default value. The query text of a GraphQL body keeps its braces.</li>
 * <li>When {@code success} and {@code fail} have the same status, they give 1 response with the headers and the body of
 * the {@code success}. For a success status, the response gets 1 error condition {@code exists="true"} for each field
 * that only the {@code fail} body has, and none for its child fields. Without such a field, and for another status,
 * the response has no error condition, with the warning {@code error-condition-not-found} at the old {@code fail}.
 * With different statuses, each of them gives 1 response with its converted headers and body.</li>
 * </ul>
 * The tests read each old file through the check, so that the result is the converted invoker as the check gives it,
 * and compare it with the invoker model of its expected file of format version 1. A warning has the line number and the
 * element path of its old part: an old {@code field} and an old {@code item}, of a header or of a field, have a
 * position among the child elements with their name, from 1, and the removed old fields count too. Another old element
 * has no position. The test of the namespaces of a real old file also reads the converted element tree.
 */
class BodyConversionTest {

	/** The check with the size limit of 1 MB, so that the converted invoker of each test file is below it. */
	private static final InvokerCheckService CHECK = InvokerCheckRun.checkService(oneMegabyte());

	/** A size limit of the XML form that no conversion of a test file passes. */
	private static final long NO_LIMIT = Long.MAX_VALUE;

	/** The number of parts of 1 letter in the text of the old array field of the file above the size limit. */
	private static final int ARRAY_PARTS = 2_000;

	/**
	 * The size limit that the indexed fields of {@value #ARRAY_PARTS} parts pass: each indexed field adds at least
	 * <code>&lt;field index="0" type="string"&gt;a&lt;/field&gt;</code>, 39 bytes, to the XML form, so they add 78,000
	 * bytes or more. The old file has fewer bytes than this limit.
	 */
	private static final long ARRAY_PARTS_LIMIT = 20_000;

	/**
	 * The number of fields with different names in the request body of the file of the bound test: the old file has
	 * about 2,300,000 bytes. On the machine where the test was written, a search that compares each field with each
	 * later field of its parent took about 12 s for these fields alone, and about 1.8 s for 40,000 fields, which is
	 * below the bound of 5 s.
	 */
	private static final int MANY_FIELDS = 100_000;

	/** The default of the setting of the size limit in MB, which the file of the bound test is below. */
	private static final int DEFAULT_MAX_SIZE_MB = 10;

	/**
	 * The largest number of MB that the check of the file of the bound test allocates in the thread of the test. On the
	 * machine where the test was written, the check of that file without a search of the names allocated about 204 MB:
	 * the read, the conversion, the check and the model of the {@value #MANY_FIELDS} fields. A search that keeps each
	 * name once adds a few MB to it.
	 */
	private static final long MAX_MANY_FIELDS_ALLOCATED_MB = 320;

	/** The public item {@code url}, on the line 4 of each old file; the endpoint starts with its placeholder. */
	private static final String URL_ITEM = "    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n";

	private static final String URL_ITEM_CONVERTED = "    <item name=\"url\" access=\"public\"/>\n";

	/** The protected item {@code token}, which a header value or a default value can name. */
	private static final String TOKEN_ITEM = "    <item name=\"token\" type=\"string\" visibility=\"protected\"/>\n";

	private static final String TOKEN_ITEM_CONVERTED = "    <item name=\"token\" access=\"protected\"/>\n";

	private static final String REQUEST_PATH = "/invoker/operations/operation[1]/request";

	private static final String RESPONSE_PATH = "/invoker/operations/operation[1]/response";

	/** An old {@code success} without a body. */
	private static final String SUCCESS = "        <success status=\"200\"/>\n";

	/** An old {@code fail} without a body. */
	private static final String FAIL = "        <fail status=\"401\"/>\n";

	/** The responses of {@link #SUCCESS} and {@link #FAIL}. */
	private static final String RESPONSES = "<response status=\"200\"/><response status=\"401\"/>";

	/**
	 * 1 object field with 1 child field: the same in the old file and in format version 1, and correct in a JSON, an XML
	 * and a form body.
	 */
	private static final String VM_FIELD = "<field name=\"vm\" type=\"object\">"
			+ "<field name=\"name\" type=\"string\"/></field>";

	/** The old request header item {@code Authorization} with the placeholder of the item {@code token}. */
	private static final String AUTHORIZATION_ITEM = "<item name=\"Authorization\" type=\"string\">{token}</item>\n";

	/** The converted header of {@link #AUTHORIZATION_ITEM}. */
	private static final String AUTHORIZATION_HEADERS = "<headers><header name=\"Authorization\">{token}</header>"
			+ "</headers>";

	/**
	 * The start of the sample file {@code ivanti.xml} of OpenCelium 5 without its description, hint, icon and tags, and
	 * its operation {@code ListMachines} as the sample file has it. The request body is an XML body for the media type
	 * {@code text/xml} with the namespaces {@code xmlns:soap} and {@code xmlns}, elements with a prefix, empty
	 * {@code __oc__attributes} and {@code __oc__value} fields, and the field {@code Filter} of the type {@code string}
	 * with child fields. The header has the item {@code Authorization} with the placeholder of the private item
	 * {@code token}, and the item {@code Content-Type}. The {@code fail} has an XML body without a field.
	 */
	private static final String IVANTI = """
			<invoker type="RESTful">
			    <name>Ivanti</name>
			    <requiredData>
			        <item name="url" type="string" visibility="public"/>
			        <item name="username" type="string" visibility="public"/>
			        <item name="password" type="string" visibility="protected"/>
			        <item name="token" type="string" visibility="private">Basic {username:password}</item>
			    </requiredData>
			    <authType>basic</authType>
			    <operations>
			        <operation name="ListMachines" type="">
			            <request>
			                <method>POST</method>
			                <endpoint>{url}</endpoint>
			                <body data="raw" format="xml" type="object">
			                    <field name="soap:Envelope" type="object">
			                        <field name="soap:Header" type="object">
			                            <field name="__oc__attributes" type="object"/>
			                            <field name="__oc__value" type="string"/>
			                        </field>
			                        <field name="__oc__attributes" type="object">
			                            <field name="xmlns:soap" type="string">http://schemas.xmlsoap.org/soap/envelope/</field>
			                        </field>
			                        <field name="soap:Body" type="object">
			                            <field name="ListMachines" type="object">
			                                <field name="__oc__attributes" type="object">
			                                    <field name="xmlns" type="string">http://landesk.com/MBSDKService/MBSDK/</field>
			                                </field>
			                                <field name="Filter" type="string">
			                                    <field name="__oc__attributes" type="object"/>
			                                    <field name="__oc__value" type="string"/>
			                                </field>
			                            </field>
			                        </field>
			                    </field>
			                </body>
			                <header>
			                    <item name="Authorization" type="string">{token}</item>
			                    <item name="Content-Type" type="string">text/xml</item>
			                </header>
			            </request>
			            <response>
			                <success status="200">
			                    <body data="raw" format="xml" type="object">
			                        <field name="env:Envelope" type="object">
			                            <field name="env:Header" type="object">
			                                <field name="__oc__attributes" type="object"/>
			                                <field name="__oc__value" type="string"/>
			                            </field>
			                            <field name="__oc__attributes" type="object">
			                                <field name="xmlns:soap" type="string">http://schemas.xmlsoap.org/soap/envelope/</field>
			                            </field>
			                            <field name="env:Body" type="object">
			                                <field name="ListMachinesResponse" type="object">
			                                    <field name="__oc__attributes" type="object">
			                                        <field name="xmlns" type="string">http://landesk.com/MBSDKService/MBSDK/</field>
			                                    </field>
			                                    <field name="ListMachinesResult" type="object">
			                                        <field name="count" type="number">
			                                            <field name="__oc__attributes" type="object"/>
			                                            <field name="__oc__value" type="string">100</field>
			                                        </field>
			                                        <field name="Devices" type="object">
			                                            <field name="Device" type="array">
			                                                <field name="GUID" type="string">
			                                                    <field name="__oc__attributes" type="object"/>
			                                                    <field name="__oc__value" type="string"/>
			                                                </field>
			                                                <field name="DeviceName" type="string">
			                                                    <field name="__oc__attributes" type="object"/>
			                                                    <field name="__oc__value" type="string"/>
			                                                </field>
			                                                <field name="DomainName" type="string">
			                                                    <field name="__oc__attributes" type="object"/>
			                                                    <field name="__oc__value" type="string"/>
			                                                </field>
			                                                <field name="LastLogin" type="string">
			                                                    <field name="__oc__attributes" type="object"/>
			                                                    <field name="__oc__value" type="string"/>
			                                                </field>
			                                                <field name="IPAddress" type="string">
			                                                    <field name="__oc__attributes" type="object"/>
			                                                    <field name="__oc__value" type="string"/>
			                                                </field>
			                                                <field name="SubNetMask" type="string">
			                                                    <field name="__oc__attributes" type="object"/>
			                                                    <field name="__oc__value" type="string"/>
			                                                </field>
			                                                <field name="MACAddress" type="string">
			                                                    <field name="__oc__attributes" type="object"/>
			                                                    <field name="__oc__value" type="string"/>
			                                                </field>
			                                                <field name="OSName" type="string">
			                                                    <field name="__oc__attributes" type="object"/>
			                                                    <field name="__oc__value" type="string"/>
			                                                </field>
			                                            </field>
			                                        </field>
			                                    </field>
			                                </field>
			                            </field>
			                        </field>
			                    </body>
			                </success>
			                <fail status="401">
			                    <body data="raw" format="xml" type="object">
			                    </body>
			                </fail>
			            </response>
			        </operation>
			    </operations>
			</invoker>
			""";

	/**
	 * The file of format version 1 with equal content to the converted invoker of {@link #IVANTI}: the computed item
	 * {@code tokenBasic}, the request header {@code Authorization}, the XML bodies with the attributes
	 * {@code @xmlns:soap} and {@code @xmlns} and the texts {@code #text}, the array {@code Device} with its child fields
	 * in {@code items}, and the response 401 without a body, because the old XML body of the {@code fail} has no field.
	 */
	private static final String IVANTI_CONVERTED = """
			<invoker formatVersion="1">
			  <name>Ivanti</name>
			  <config>
			    <item name="url" access="public"/>
			    <item name="username" access="public"/>
			    <item name="password" access="protected"/>
			    <item name="tokenBasic" access="private" encode="base64">{username}:{password}</item>
			    <item name="token" access="private">Basic {tokenBasic}</item>
			  </config>
			  <operations>
			    <operation id="ListMachines" name="ListMachines">
			      <request method="POST" url="{url}">
			        <headers>
			          <header name="Authorization">{token}</header>
			        </headers>
			        <body contentType="text/xml" type="object">
			          <field name="soap:Envelope" type="object">
			            <field name="soap:Header" type="object">
			              <field name="#text" type="string"/>
			            </field>
			            <field name="@xmlns:soap" type="string">http://schemas.xmlsoap.org/soap/envelope/</field>
			            <field name="soap:Body" type="object">
			              <field name="ListMachines" type="object">
			                <field name="@xmlns" type="string">http://landesk.com/MBSDKService/MBSDK/</field>
			                <field name="Filter" type="object">
			                  <field name="#text" type="string"/>
			                </field>
			              </field>
			            </field>
			          </field>
			        </body>
			      </request>
			      <responses>
			        <response status="200">
			          <body contentType="application/xml" type="object">
			            <field name="env:Envelope" type="object">
			              <field name="env:Header" type="object">
			                <field name="#text" type="string"/>
			              </field>
			              <field name="@xmlns:soap" type="string">http://schemas.xmlsoap.org/soap/envelope/</field>
			              <field name="env:Body" type="object">
			                <field name="ListMachinesResponse" type="object">
			                  <field name="@xmlns" type="string">http://landesk.com/MBSDKService/MBSDK/</field>
			                  <field name="ListMachinesResult" type="object">
			                    <field name="count" type="object">
			                      <field name="#text" type="string">100</field>
			                    </field>
			                    <field name="Devices" type="object">
			                      <field name="Device" type="array">
			                        <items type="object">
			                          <field name="GUID" type="object"><field name="#text" type="string"/></field>
			                          <field name="DeviceName" type="object"><field name="#text" type="string"/></field>
			                          <field name="DomainName" type="object"><field name="#text" type="string"/></field>
			                          <field name="LastLogin" type="object"><field name="#text" type="string"/></field>
			                          <field name="IPAddress" type="object"><field name="#text" type="string"/></field>
			                          <field name="SubNetMask" type="object"><field name="#text" type="string"/></field>
			                          <field name="MACAddress" type="object"><field name="#text" type="string"/></field>
			                          <field name="OSName" type="object"><field name="#text" type="string"/></field>
			                        </items>
			                      </field>
			                    </field>
			                  </field>
			                </field>
			              </field>
			            </field>
			          </body>
			        </response>
			        <response status="401"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * The sample file {@code GraphQLZero.xml} of OpenCelium 5 without its description, hint and icon: a test operation
	 * with a GraphQL request body whose query text has braces, and a {@code success} and a {@code fail} of different
	 * statuses. The request, the {@code success} and the {@code fail} each have the header item {@code Content-Type}
	 * without the attribute {@code type}, and the {@code fail} body has an array field without a child field.
	 */
	private static final String GRAPHQL_ZERO = """
			<invoker type="RESTful">
			    <name>GraphQLZero</name>
			    <authType>apikey</authType>
			    <requiredData>
			        <item name="url" type="text" visibility="public"></item>
			    </requiredData>
			    <operations>
			        <operation name="query" type="test">
			            <request>
			                <method>POST</method>
			                <endpoint>{url}</endpoint>
			                <header>
			                    <item name="Content-Type">application/json</item>
			                </header>
			                <body format="json" type="object" data="graphql">
			                    <field name="query" type="string">{ __typename }</field>
			                </body>
			            </request>
			            <response>
			                <success status="200">
			                    <header>
			                        <item name="Content-Type">application/json</item>
			                    </header>
			                    <body format="json" type="object" data="raw">
			                        <field name="data" type="object"></field>
			                    </body>
			                </success>
			                <fail status="400">
			                    <header>
			                        <item name="Content-Type">application/json</item>
			                    </header>
			                    <body format="json" type="object" data="raw">
			                        <field name="errors" type="array"></field>
			                    </body>
			                </fail>
			            </response>
			        </operation>
			    </operations>
			</invoker>
			""";

	/** The file of format version 1 with equal content to the converted invoker of {@link #GRAPHQL_ZERO}. */
	private static final String GRAPHQL_ZERO_CONVERTED = """
			<invoker formatVersion="1">
			  <name>GraphQLZero</name>
			  <config>
			    <item name="url" access="public"/>
			  </config>
			  <operations test="query">
			    <operation id="query" name="query">
			      <request method="POST" url="{url}">
			        <body contentType="application/json" type="object" graphql="true">
			          <field name="query" type="string">{ __typename }</field>
			        </body>
			      </request>
			      <responses>
			        <response status="200">
			          <body contentType="application/json" type="object">
			            <field name="data" type="object"/>
			          </body>
			        </response>
			        <response status="400">
			          <body contentType="application/json" type="object">
			            <field name="errors" type="array"><items/></field>
			          </body>
			        </response>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	private final LegacyInvokerConverter converter = new LegacyInvokerConverter();

	@ParameterizedTest(name = "{0}")
	@MethodSource("formats")
	void checkGivesTheBodyTheMediaTypeOfItsFormatWhenTheOldRequestHasNoContentTypeHeaderItem(String rule,
			String oldAttributes, String convertedAttributes) {
		CheckResult result = assertConvertedTo(oldFile("", "        <body" + oldAttributes + ">" + VM_FIELD + "</body>\n"),
				convertedFile("", "<body " + convertedAttributes + ">" + VM_FIELD + "</body>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> formats() {
		return Stream.of(
				arguments("json", " data=\"raw\" format=\"json\" type=\"object\"",
						"contentType=\"application/json\" type=\"object\""),
				arguments("xml", " data=\"raw\" format=\"xml\" type=\"object\"",
						"contentType=\"application/xml\" type=\"object\""),
				arguments("x-www-form-urlencoded", " data=\"raw\" format=\"x-www-form-urlencoded\" type=\"object\"",
						"contentType=\"application/x-www-form-urlencoded\" type=\"object\""),
				arguments("no format and no type", "", "contentType=\"application/json\""));
	}

	/**
	 * The old {@code success} has a body without a field and without a text, the same as a request body without a
	 * field. The response keeps its status and its other parts, and only a request gives a warning for its header item
	 * {@code Content-Type}. An empty element {@code header} gives no headers.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("responseBodiesWithoutAField")
	void checkGivesTheResponseNoBodyAndNoWarningWhenTheOldResponseBodyHasNoFieldAndNoText(String rule,
			String oldParts, String convertedParts) {
		CheckResult result = assertConvertedTo(
				oldFile("", "", "        <success status=\"200\">\n" + oldParts + "        </success>\n", FAIL),
				convertedFile("", "", "<response status=\"200\">" + convertedParts + "</response><response status=\"401\"/>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> responseBodiesWithoutAField() {
		return Stream.of(
				arguments("the format text and the type string", "          <header/>\n"
						+ "          <body data=\"raw\" format=\"text\" type=\"string\">\n          </body>\n", ""),
				arguments("the format json and the type object", "          <header/>\n"
						+ "          <body data=\"raw\" format=\"json\" type=\"object\"/>\n", ""),
				arguments("no attribute", "          <header/>\n          <body/>\n", ""),
				arguments("the header items X-Request-Id and Content-Type", "          <header>\n"
						+ "            <item name=\"X-Request-Id\" type=\"string\">r1</item>\n"
						+ "            <item name=\"Content-Type\" type=\"string\">application/json</item>\n"
						+ "          </header>\n"
						+ "          <body data=\"raw\" format=\"json\" type=\"object\"/>\n",
						"<headers><header name=\"X-Request-Id\">r1</header></headers>"));
	}

	/**
	 * The old {@code success} has a body of the format {@code text} with a text and without a field, so it stays a body.
	 * The test reads only the attributes of the body in the converted element tree: the converted form of the text of an
	 * old body is not a part of this test.
	 */
	@Test
	void convertGivesTheMediaTypeTextPlainWithoutFormatDataAndTypeWhenTheOldResponseBodyHasTheFormatTextAndAText() {
		XmlElement invoker = convert(oldFile("", "", "        <success status=\"200\">\n"
				+ "          <body data=\"raw\" format=\"text\" type=\"string\">some text</body>\n"
				+ "        </success>\n", FAIL));

		XmlElement body = invoker.child("operations").child("operation").child("responses").child("response")
			.child("body");
		assertThat(body).as("the body of the response").isNotNull();
		assertThat(body.attribute("contentType")).as("the media type of the body").isEqualTo("text/plain");
		assertThat(body.attribute("format")).as("the attribute format of the body").isNull();
		assertThat(body.attribute("data")).as("the attribute data of the body").isNull();
		assertThat(body.attribute("type")).as("the type of the body").isNull();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("contentTypeItems")
	void checkGivesTheBodyTheMediaTypeOfTheContentTypeHeaderItemWithoutTheItemWhenTheOldPartHasThatItem(String rule,
			String oldFile, String convertedFile) {
		CheckResult result = assertConvertedTo(oldFile, convertedFile);

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> contentTypeItems() {
		return Stream.of(
				arguments("a request body with the format json",
						oldFile("", "        <header>\n"
								+ "          <item name=\"Content-Type\" type=\"string\">application/vnd.api+json</item>\n"
								+ "        </header>\n"
								+ "        <body data=\"raw\" format=\"json\" type=\"object\">" + VM_FIELD + "</body>\n"),
						convertedFile("",
								"<body contentType=\"application/vnd.api+json\" type=\"object\">" + VM_FIELD + "</body>")),
				arguments("a name in lower case and a media type with a parameter",
						oldFile("", "        <header>\n"
								+ "          <item name=\"content-type\" type=\"string\">text/xml; charset=utf-8</item>\n"
								+ "        </header>\n"
								+ "        <body data=\"raw\" format=\"xml\" type=\"object\">" + VM_FIELD + "</body>\n"),
						convertedFile("",
								"<body contentType=\"text/xml; charset=utf-8\" type=\"object\">" + VM_FIELD + "</body>")),
				arguments("another header item before it",
						oldFile(TOKEN_ITEM, "        <header>\n"
								+ "          " + AUTHORIZATION_ITEM
								+ "          <item name=\"Content-Type\" type=\"string\">application/json</item>\n"
								+ "        </header>\n"
								+ "        <body data=\"raw\" format=\"json\" type=\"object\">" + VM_FIELD + "</body>\n"),
						convertedFile(TOKEN_ITEM_CONVERTED, AUTHORIZATION_HEADERS
								+ "<body contentType=\"application/json\" type=\"object\">" + VM_FIELD + "</body>")),
				arguments("a response body",
						oldFile("", "", "        <success status=\"200\">\n"
								+ "          <header>\n"
								+ "            <item name=\"Content-Type\" type=\"string\">application/hal+json</item>\n"
								+ "          </header>\n"
								+ "          <body data=\"raw\" format=\"json\" type=\"object\">" + VM_FIELD + "</body>\n"
								+ "        </success>\n", FAIL),
						convertedFile("", "", "<response status=\"200\"><body contentType=\"application/hal+json\" "
								+ "type=\"object\">" + VM_FIELD + "</body></response><response status=\"401\"/>")));
	}

	/** The old request has no header item {@code Content-Type}, so no part goes away with a warning. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<body/>", "<body data=\"raw\" format=\"json\" type=\"object\"/>",
			"<body data=\"raw\" format=\"xml\" type=\"object\">\n        </body>" })
	void checkGivesTheRequestNoBodyAndNoWarningWhenTheOldRequestBodyHasNoFieldAndNoText(String body) {
		CheckResult result = assertConvertedTo(
				oldFile(TOKEN_ITEM, "        <header>\n          " + AUTHORIZATION_ITEM + "        </header>\n        " + body
						+ "\n"),
				convertedFile(TOKEN_ITEM_CONVERTED, AUTHORIZATION_HEADERS));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/** The header item {@code Content-Type} is the item 2 of the old element {@code header}. */
	@Test
	void checkGivesContentTypeHeaderRemovedAtTheOldHeaderItemWhenTheOldRequestBodyHasNoFieldAndNoText() {
		String oldFile = oldFile(TOKEN_ITEM, "        <header>\n"
				+ "          " + AUTHORIZATION_ITEM
				+ "          <item name=\"Content-Type\" type=\"string\">application/json</item>\n"
				+ "        </header>\n"
				+ "        <body data=\"raw\" format=\"json\" type=\"object\"/>\n");

		CheckResult result = assertConvertedTo(oldFile, convertedFile(TOKEN_ITEM_CONVERTED, AUTHORIZATION_HEADERS));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "name=\"Content-Type\""), REQUEST_PATH + "/header/item[2]",
					"content-type-header-removed"));
	}

	/**
	 * The old request has no element {@code body}, and the header item {@code Content-Type} is the item 2 of the old
	 * element {@code header}.
	 */
	@Test
	void checkGivesContentTypeHeaderRemovedAtTheOldHeaderItemWhenTheOldRequestHasNoBodyElement() {
		String oldFile = oldFile(TOKEN_ITEM, "        <header>\n"
				+ "          " + AUTHORIZATION_ITEM
				+ "          <item name=\"Content-Type\" type=\"string\">application/json</item>\n"
				+ "        </header>\n");

		CheckResult result = assertConvertedTo(oldFile, convertedFile(TOKEN_ITEM_CONVERTED, AUTHORIZATION_HEADERS));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "name=\"Content-Type\""), REQUEST_PATH + "/header/item[2]",
					"content-type-header-removed"));
	}

	/**
	 * The header item {@code Content-Type} has no text, so the attribute {@code format} of the body gives the media
	 * type, and the item is no header. The body has fields, so no part goes away with a warning.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("contentTypeItemsWithoutText")
	void checkGivesTheBodyTheMediaTypeOfItsFormatWithoutTheItemWhenTheContentTypeHeaderItemHasNoText(String rule,
			String oldFile, String convertedFile) {
		CheckResult result = assertConvertedTo(oldFile, convertedFile);

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> contentTypeItemsWithoutText() {
		return Stream.of(
				arguments("a request",
						oldFile(TOKEN_ITEM, "        <header>\n"
								+ "          " + AUTHORIZATION_ITEM
								+ "          <item name=\"Content-Type\" type=\"string\"/>\n"
								+ "        </header>\n"
								+ "        <body data=\"raw\" format=\"xml\" type=\"object\">" + VM_FIELD + "</body>\n"),
						convertedFile(TOKEN_ITEM_CONVERTED, AUTHORIZATION_HEADERS
								+ "<body contentType=\"application/xml\" type=\"object\">" + VM_FIELD + "</body>")),
				arguments("a response",
						oldFile("", "", "        <success status=\"200\">\n"
								+ "          <header>\n"
								+ "            <item name=\"Content-Type\" type=\"string\"/>\n"
								+ "          </header>\n"
								+ "          <body data=\"raw\" format=\"x-www-form-urlencoded\" type=\"object\">" + VM_FIELD
								+ "</body>\n"
								+ "        </success>\n", FAIL),
						convertedFile("", "", "<response status=\"200\"><body "
								+ "contentType=\"application/x-www-form-urlencoded\" type=\"object\">" + VM_FIELD
								+ "</body></response><response status=\"401\"/>")));
	}

	/**
	 * The item {@code Content-Type} of a response without an old body is no header of the response either, and only a
	 * request gives a warning for it.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("headerItems")
	void checkGivesAHeaderForEachOldHeaderItemInTheOrderOfTheFileWhenTheOldPartHasHeaderItems(String rule,
			String oldFile, String convertedFile) {
		CheckResult result = assertConvertedTo(oldFile, convertedFile);

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> headerItems() {
		return Stream.of(
				arguments("request items with and without a type and a text",
						oldFile(TOKEN_ITEM, "        <header>\n"
								+ "          <item name=\"X-Api-Version\" type=\"string\">2</item>\n"
								+ "          " + AUTHORIZATION_ITEM
								+ "          <item name=\"X-Trace-Id\"/>\n"
								+ "        </header>\n"),
						convertedFile(TOKEN_ITEM_CONVERTED, "<headers><header name=\"X-Api-Version\">2</header>"
								+ "<header name=\"Authorization\">{token}</header><header name=\"X-Trace-Id\"/></headers>")),
				arguments("an empty element header of a request", oldFile("", "        <header/>\n"),
						convertedFile("", "")),
				arguments("a response item",
						oldFile("", "", SUCCESS, "        <fail status=\"404\">\n"
								+ "          <header>\n"
								+ "            <item name=\"X-Error-Code\" type=\"string\">E42</item>\n"
								+ "          </header>\n"
								+ "        </fail>\n"),
						convertedFile("", "", "<response status=\"200\"/><response status=\"404\"><headers>"
								+ "<header name=\"X-Error-Code\">E42</header></headers></response>")),
				arguments("response items with the item Content-Type and no element body",
						oldFile("", "", SUCCESS, "        <fail status=\"404\">\n"
								+ "          <header>\n"
								+ "            <item name=\"X-Error-Code\" type=\"string\">E42</item>\n"
								+ "            <item name=\"Content-Type\" type=\"string\">application/json</item>\n"
								+ "          </header>\n"
								+ "        </fail>\n"),
						convertedFile("", "", "<response status=\"200\"/><response status=\"404\"><headers>"
								+ "<header name=\"X-Error-Code\">E42</header></headers></response>")));
	}

	/**
	 * The file has the items {@code url} and {@code token} and no item {@code session}. In the GraphQL body, only the
	 * top-level field {@code query} holds the query text.
	 */
	@Test
	void checkEscapesEachOpeningBraceThatStartsNoPlaceholderOfAnItemWhenAHeaderValueOrADefaultValueHasOne() {
		String oldFile = oldFile(TOKEN_ITEM, "        <header>\n"
				+ "          <item name=\"X-Filter\" type=\"string\">{\"state\":\"on\"}</item>\n"
				+ "          <item name=\"X-Session\" type=\"string\">Bearer {session}</item>\n"
				+ "          <item name=\"X-Key\" type=\"string\">{token}{url}</item>\n"
				+ "        </header>\n"
				+ "        <body data=\"graphql\" format=\"json\" type=\"object\">\n"
				+ "          <field name=\"query\" type=\"string\">query { vm(id: 1) { name } }</field>\n"
				+ "          <field name=\"variables\" type=\"string\">{\"id\":1}</field>\n"
				+ "          <field name=\"apiKey\" type=\"string\">{token}</field>\n"
				+ "        </body>\n");

		assertConvertedTo(oldFile, convertedFile(TOKEN_ITEM_CONVERTED, "<headers>"
				+ "<header name=\"X-Filter\">\\{\"state\":\"on\"}</header>"
				+ "<header name=\"X-Session\">Bearer \\{session}</header>"
				+ "<header name=\"X-Key\">{token}{url}</header></headers>"
				+ "<body contentType=\"application/json\" type=\"object\" graphql=\"true\">"
				+ "<field name=\"query\" type=\"string\">query { vm(id: 1) { name } }</field>"
				+ "<field name=\"variables\" type=\"string\">\\{\"id\":1}</field>"
				+ "<field name=\"apiKey\" type=\"string\">{token}</field></body>"));
	}

	/**
	 * The query text <code>{ __typename }</code> keeps its braces. The {@code success} and the {@code fail} have
	 * different statuses, so each gives 1 response with its converted body. The type {@code text} of the old item
	 * {@code url} is no type of a field, and the item loses it without a warning.
	 */
	@Test
	void checkGivesAGraphqlBodyWhoseQueryKeepsItsBracesWhenTheOldBodyHasTheDataGraphql() {
		CheckResult result = assertConvertedTo(GRAPHQL_ZERO, GRAPHQL_ZERO_CONVERTED);

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The body of the {@code success} has {@code data="graphql"}, as the answer of a GraphQL request has in the sample
	 * files, and no field {@code query}. Only a request body is a GraphQL body.
	 */
	@Test
	void checkGivesTheResponseBodyNoAttributeGraphqlWhenTheOldResponseBodyHasTheDataGraphql() {
		String fields = "<field name=\"data\" type=\"object\"><field name=\"site\" type=\"object\"/></field>";

		CheckResult result = assertConvertedTo(
				oldFile("", "", "        <success status=\"200\">\n"
						+ "          <body data=\"graphql\" format=\"json\" type=\"object\">" + fields + "</body>\n"
						+ "        </success>\n", FAIL),
				convertedFile("", "", "<response status=\"200\"><body contentType=\"application/json\" type=\"object\">"
						+ fields + "</body></response><response status=\"401\"/>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The form of the sample file {@code fake_invoker.xml} of OpenCelium 5: the field {@code query} of the GraphQL
	 * request body has the type {@code object} and no text. It loses its type, without a warning, and the field
	 * {@code variables} of the same body keeps its type.
	 */
	@Test
	void checkGivesTheFieldQueryNoTypeWithoutAWarningWhenTheOldGraphqlRequestBodyHasAQueryOfTheTypeObject() {
		String variables = "<field name=\"variables\" type=\"object\"><field name=\"first\" type=\"integer\">10</field>"
				+ "</field>";

		CheckResult result = assertConvertedTo(
				oldFile("", "        <body data=\"graphql\" format=\"json\" type=\"object\">\n"
						+ "          <field name=\"query\" type=\"object\"/>\n"
						+ "          " + variables + "\n"
						+ "        </body>\n"),
				convertedFile("", "<body contentType=\"application/json\" type=\"object\" graphql=\"true\">"
						+ "<field name=\"query\"/>" + variables + "</body>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/** Only the top-level field {@code query} of a GraphQL request body loses its type. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("queryFieldsOutsideAGraphqlRequest")
	void checkKeepsTheTypeOfTheFieldQueryWhenTheOldBodyIsNoGraphqlRequestBody(String rule, String oldFile,
			String convertedFile) {
		CheckResult result = assertConvertedTo(oldFile, convertedFile);

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> queryFieldsOutsideAGraphqlRequest() {
		String query = "<field name=\"query\" type=\"object\"><field name=\"text\" type=\"string\"/></field>";
		String graphqlFields = "<field name=\"query\" type=\"string\">query { items { name } }</field>"
				+ "<field name=\"variables\" type=\"object\">" + query + "</field>";
		return Stream.of(
				arguments("a request body without the data graphql",
						oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">" + query + "</body>\n"),
						convertedFile("", "<body contentType=\"application/json\" type=\"object\">" + query + "</body>")),
				arguments("a response body with the data graphql",
						oldFile("", "", "        <success status=\"200\">\n"
								+ "          <body data=\"graphql\" format=\"json\" type=\"object\">" + query + "</body>\n"
								+ "        </success>\n", FAIL),
						convertedFile("", "", "<response status=\"200\"><body contentType=\"application/json\" "
								+ "type=\"object\">" + query + "</body></response><response status=\"401\"/>")),
				arguments("a child field of a GraphQL request body",
						oldFile("", "        <body data=\"graphql\" format=\"json\" type=\"object\">" + graphqlFields
								+ "</body>\n"),
						convertedFile("", "<body contentType=\"application/json\" type=\"object\" graphql=\"true\">"
								+ graphqlFields + "</body>")));
	}

	/**
	 * The media type of the converted body is a text or binary media type, so the body loses its fields and its type,
	 * and the old {@code body} gives 1 warning {@code body-fields-removed} at its line and its old path, also for
	 * several fields and child fields. A removed field with a part that has its own warning rule, an unknown type or a
	 * name of another field, gives no warning of its own.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textBodiesWithFields")
	void checkGivesABodyWithoutFieldsWithBodyFieldsRemovedWhenTheOldBodyWithFieldsHasATextOrBinaryMediaType(
			String rule, String oldFile, String convertedFile, String bodyPath) {
		CheckResult result = assertConvertedTo(oldFile, convertedFile);

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "<body"), bodyPath, "body-fields-removed"));
	}

	static Stream<Arguments> textBodiesWithFields() {
		return Stream.of(
				arguments("a fail with another status and the header item text/plain",
						oldFile("", "", SUCCESS, "        <fail status=\"400\">\n"
								+ "          <header>\n"
								+ "            <item name=\"Content-Type\" type=\"string\">text/plain</item>\n"
								+ "          </header>\n"
								+ "          <body>\n"
								+ "            <field name=\"error\" type=\"string\"/>\n"
								+ "          </body>\n"
								+ "        </fail>\n"),
						convertedFile("", "", "<response status=\"200\"/><response status=\"400\">"
								+ "<body contentType=\"text/plain\"/></response>"),
						RESPONSE_PATH + "/fail/body"),
				arguments("a request with the header item text/plain",
						oldFile("", "        <header>\n"
								+ "          <item name=\"Content-Type\" type=\"string\">text/plain</item>\n"
								+ "        </header>\n"
								+ "        <body data=\"raw\" format=\"json\" type=\"object\">" + VM_FIELD + "</body>\n"),
						convertedFile("", "<body contentType=\"text/plain\"/>"), REQUEST_PATH + "/body"),
				arguments("a request body with the format text",
						oldFile("", "        <body data=\"raw\" format=\"text\" type=\"string\">"
								+ "<field name=\"message\" type=\"string\"/></body>\n"),
						convertedFile("", "<body contentType=\"text/plain\"/>"), REQUEST_PATH + "/body"),
				arguments("a success with the header item text/html, several fields, child fields, an unknown type and "
						+ "2 fields with 1 name",
						oldFile("", "", "        <success status=\"200\">\n"
								+ "          <header>\n"
								+ "            <item name=\"Content-Type\" type=\"string\">text/html</item>\n"
								+ "          </header>\n"
								+ "          <body data=\"raw\" format=\"json\" type=\"object\">" + VM_FIELD
								+ "<field name=\"footer\" type=\"string\"/><field name=\"footer\" type=\"string\"/>"
								+ "<field name=\"links\" type=\"objects\"/><field name=\"tags\" type=\"array\">"
								+ "<field name=\"tag\" type=\"string\"/></field></body>\n"
								+ "        </success>\n", FAIL),
						convertedFile("", "", "<response status=\"200\"><body contentType=\"text/html\"/></response>"
								+ "<response status=\"401\"/>"),
						RESPONSE_PATH + "/success/body"),
				arguments("a request with the header item application/octet-stream",
						oldFile("", "        <header>\n"
								+ "          <item name=\"Content-Type\" type=\"string\">"
								+ "application/octet-stream</item>\n"
								+ "        </header>\n"
								+ "        <body data=\"raw\" format=\"json\" type=\"object\">"
								+ "<field name=\"file\" type=\"string\"/></body>\n"),
						convertedFile("", "<body contentType=\"application/octet-stream\"/>"), REQUEST_PATH + "/body"));
	}

	@Test
	void checkKeepsTheNameTheTypeTheFlagsAndTheDefaultValueOfEachFieldWhenTheOldFieldHasThem() {
		String fields = "<field name=\"id\" type=\"integer\" required=\"true\">5</field>"
				+ "<field name=\"note\" type=\"string\" nullable=\"true\">web server</field>"
				+ "<field name=\"active\" type=\"boolean\" required=\"false\">true</field>"
				+ "<field name=\"ratio\" type=\"number\"/>"
				+ "<field name=\"spec\" type=\"object\"/>";

		CheckResult result = assertConvertedTo(
				oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">" + fields + "</body>\n"),
				convertedFile("", "<body contentType=\"application/json\" type=\"object\">" + fields + "</body>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { " type=\"string\"", " type=\"number\"", " type=\"boolean\"", "" })
	void checkGivesTheTypeObjectWithoutAWarningWhenTheOldFieldHasChildFieldsAndAnotherType(String type) {
		String child = "<field name=\"id\" type=\"integer\"/>";

		CheckResult result = assertConvertedTo(
				oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\"><field name=\"owner\"" + type
						+ ">" + child + "</field></body>\n"),
				convertedFile("", "<body contentType=\"application/json\" type=\"object\"><field name=\"owner\" "
						+ "type=\"object\">" + child + "</field></body>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The field {@code spec} is the field 2 of the field 1 of the request body, and the field {@code links} is the
	 * field 2 of the body of the {@code success}. A field without a type is a text.
	 */
	@ParameterizedTest(name = "type=\"{0}\"")
	@ValueSource(strings = { "objects", "openapi", "text", "" })
	void checkGivesFieldTypeRemovedAndAFieldWithoutATypeWhenTheOldFieldHasAnUnknownType(String type) {
		String oldFile = oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "          <field name=\"vm\" type=\"object\">\n"
				+ "            <field name=\"name\" type=\"string\"/>\n"
				+ "            <field name=\"spec\" type=\"" + type + "\"/>\n"
				+ "          </field>\n"
				+ "        </body>\n", "        <success status=\"200\">\n"
						+ "          <body data=\"raw\" format=\"json\" type=\"object\">\n"
						+ "            <field name=\"id\" type=\"integer\"/>\n"
						+ "            <field name=\"links\" type=\"" + type + "\"/>\n"
						+ "          </body>\n"
						+ "        </success>\n", FAIL);

		CheckResult result = assertConvertedTo(oldFile, convertedFile("",
				"<body contentType=\"application/json\" type=\"object\"><field name=\"vm\" type=\"object\">"
						+ "<field name=\"name\" type=\"string\"/><field name=\"spec\"/></field></body>",
				"<response status=\"200\"><body contentType=\"application/json\" type=\"object\">"
						+ "<field name=\"id\" type=\"integer\"/><field name=\"links\"/></body></response>"
						+ "<response status=\"401\"/>"));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(
					tuple(lineOf(oldFile, "name=\"spec\""), REQUEST_PATH + "/body/field[1]/field[2]", "field-type-removed"),
					tuple(lineOf(oldFile, "name=\"links\""), RESPONSE_PATH + "/success/body/field[2]",
							"field-type-removed"));
	}

	/**
	 * The field {@code managedDisk} is the field 2 of the field 1 of the request body, and it has the child field
	 * {@code id}, as in the sample files of Azure. The unknown type goes away with its warning, and the child fields give
	 * the field the type {@code object}.
	 */
	@ParameterizedTest(name = "type=\"{0}\"")
	@ValueSource(strings = { "objects", "" })
	void checkGivesTheTypeObjectAndFieldTypeRemovedWhenTheOldFieldHasAnUnknownTypeAndChildFields(String type) {
		String oldFile = oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "          <field name=\"storage\" type=\"object\">\n"
				+ "            <field name=\"caching\" type=\"string\"/>\n"
				+ "            <field name=\"managedDisk\" type=\"" + type + "\">\n"
				+ "              <field name=\"id\" type=\"string\"/>\n"
				+ "            </field>\n"
				+ "          </field>\n"
				+ "        </body>\n");

		CheckResult result = assertConvertedTo(oldFile, convertedFile("",
				"<body contentType=\"application/json\" type=\"object\"><field name=\"storage\" type=\"object\">"
						+ "<field name=\"caching\" type=\"string\"/><field name=\"managedDisk\" type=\"object\">"
						+ "<field name=\"id\" type=\"string\"/></field></field></body>"));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "name=\"managedDisk\""), REQUEST_PATH + "/body/field[1]/field[2]",
					"field-type-removed"));
	}

	/**
	 * The last old field with the name stays, and each old field before it gives the warning
	 * {@code duplicate-field-removed} at its line and its old path, in the order of the file.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("duplicateFields")
	void checkKeepsTheLastFieldWithDuplicateFieldRemovedForEachFieldBeforeItWhenAParentHasFieldsWithTheSameName(
			String rule, String oldFile, String convertedFile, List<Tuple> warnings) {
		CheckResult result = assertConvertedTo(oldFile, convertedFile);

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactlyElementsOf(warnings);
	}

	static Stream<Arguments> duplicateFields() {
		String stringThenObject = oldFile("", "", "        <success status=\"200\">\n"
				+ "          <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "            <field name=\"value\" type=\"array\">\n"
				+ "              <field name=\"id\" type=\"string\"/>\n"
				+ "              <field name=\"state\" type=\"string\"/>\n"
				+ "              <field name=\"state\" type=\"object\">\n"
				+ "                <field name=\"quotaId\" type=\"string\"/>\n"
				+ "              </field>\n"
				+ "            </field>\n"
				+ "          </body>\n"
				+ "        </success>\n", FAIL);
		String equalArrays = oldFile("", "", "        <success status=\"200\">\n"
				+ "          <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "            <field name=\"dns\" type=\"object\">\n"
				+ "              <field name=\"ip_addresses\" type=\"array\"/>\n"
				+ "              <field name=\"ip_addresses\" type=\"array\"/>\n"
				+ "            </field>\n"
				+ "            <field name=\"dns_values\" type=\"object\"/>\n"
				+ "          </body>\n"
				+ "        </success>\n", FAIL);
		String threeFields = oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "          <field name=\"id\" type=\"integer\"/>\n"
				+ "          <field name=\"note\" type=\"string\">first</field>\n"
				+ "          <field name=\"note\" type=\"string\">second</field>\n"
				+ "          <field name=\"note\" type=\"integer\">3</field>\n"
				+ "        </body>\n");
		String requestAndResponse = oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "          <field name=\"vm\" type=\"object\">\n"
				+ "            <field name=\"name\" type=\"string\"/>\n"
				+ "            <field name=\"name\" type=\"string\">web</field>\n"
				+ "          </field>\n"
				+ "        </body>\n", "        <success status=\"200\">\n"
						+ "          <body data=\"raw\" format=\"json\" type=\"object\">\n"
						+ "            <field name=\"id\" type=\"string\"/>\n"
						+ "            <field name=\"id\" type=\"integer\"/>\n"
						+ "          </body>\n"
						+ "        </success>\n", FAIL);
		return Stream.of(
				arguments("a string field and then an object field in the items of an array of a response body",
						stringThenObject,
						convertedFile("", "", "<response status=\"200\"><body contentType=\"application/json\" "
								+ "type=\"object\"><field name=\"value\" type=\"array\"><items type=\"object\">"
								+ "<field name=\"id\" type=\"string\"/><field name=\"state\" type=\"object\">"
								+ "<field name=\"quotaId\" type=\"string\"/></field></items></field></body></response>"
								+ "<response status=\"401\"/>"),
						List.of(tuple(lineOf(stringThenObject, "name=\"state\" type=\"string\""),
								RESPONSE_PATH + "/success/body/field[1]/field[2]", "duplicate-field-removed"))),
				arguments("2 equal array fields in an object field of a response body", equalArrays,
						convertedFile("", "", "<response status=\"200\"><body contentType=\"application/json\" "
								+ "type=\"object\"><field name=\"dns\" type=\"object\"><field name=\"ip_addresses\" "
								+ "type=\"array\"><items/></field></field><field name=\"dns_values\" type=\"object\"/>"
								+ "</body></response><response status=\"401\"/>"),
						List.of(tuple(linesOf(equalArrays, "name=\"ip_addresses\"").getFirst(),
								RESPONSE_PATH + "/success/body/field[1]/field[1]", "duplicate-field-removed"))),
				arguments("3 fields with 1 name in a request body", threeFields,
						convertedFile("", "<body contentType=\"application/json\" type=\"object\">"
								+ "<field name=\"id\" type=\"integer\"/><field name=\"note\" type=\"integer\">3</field>"
								+ "</body>"),
						List.of(tuple(lineOf(threeFields, ">first<"), REQUEST_PATH + "/body/field[2]",
								"duplicate-field-removed"),
								tuple(lineOf(threeFields, ">second<"), REQUEST_PATH + "/body/field[3]",
										"duplicate-field-removed"))),
				arguments("child fields of a request body and fields of a response body", requestAndResponse,
						convertedFile("", "<body contentType=\"application/json\" type=\"object\">"
								+ "<field name=\"vm\" type=\"object\"><field name=\"name\" type=\"string\">web</field>"
								+ "</field></body>",
								"<response status=\"200\"><body contentType=\"application/json\" type=\"object\">"
										+ "<field name=\"id\" type=\"integer\"/></body></response>"
										+ "<response status=\"401\"/>"),
						List.of(tuple(lineOf(requestAndResponse, "name=\"name\" type=\"string\"/>"),
								REQUEST_PATH + "/body/field[1]/field[1]", "duplicate-field-removed"),
								tuple(lineOf(requestAndResponse, "name=\"id\" type=\"string\""),
										RESPONSE_PATH + "/success/body/field[1]", "duplicate-field-removed"))));
	}

	/** The field {@code name} is in the body, in the object {@code owner} and in the object {@code group}. */
	@Test
	void checkKeepsEachFieldWithoutAWarningWhenFieldsWithTheSameNameHaveDifferentParents() {
		String fields = "<field name=\"name\" type=\"string\"/>"
				+ "<field name=\"owner\" type=\"object\"><field name=\"name\" type=\"string\"/></field>"
				+ "<field name=\"group\" type=\"object\"><field name=\"name\" type=\"string\"/></field>";

		CheckResult result = assertConvertedTo(
				oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">" + fields + "</body>\n"),
				convertedFile("", "<body contentType=\"application/json\" type=\"object\">" + fields + "</body>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The form of the sample file {@code fake_invoker.xml} of OpenCelium 5: the array field {@code items} has 2 child
	 * elements {@code item}, each with 2 fields {@code query}. Each {@code item} goes away with its fields and gives the
	 * warning {@code field-part-removed}, and the fields in it give no warning. The array then has no child field and no
	 * text, so it gets {@code items} without a type.
	 */
	@Test
	void checkGivesAnArrayWithoutChildFieldsWithFieldPartRemovedForEachItemWhenTheOldArrayFieldHasItemElements() {
		String oldFile = oldFile("", "", "        <success status=\"200\">\n"
				+ "          <body data=\"graphql\" format=\"json\" type=\"object\">\n"
				+ "            <field name=\"data\" type=\"object\">\n"
				+ "              <field name=\"items\" type=\"array\">\n"
				+ "                <item index=\"0\">\n"
				+ "                  <field name=\"query\" type=\"object\"/>\n"
				+ "                  <field name=\"query\" type=\"object\"/>\n"
				+ "                </item>\n"
				+ "                <item index=\"1\">\n"
				+ "                  <field name=\"query\" type=\"object\"/>\n"
				+ "                  <field name=\"query\" type=\"object\"/>\n"
				+ "                </item>\n"
				+ "              </field>\n"
				+ "            </field>\n"
				+ "          </body>\n"
				+ "        </success>\n", FAIL);

		CheckResult result = assertConvertedTo(oldFile, convertedFile("", "",
				"<response status=\"200\"><body contentType=\"application/json\" type=\"object\">"
						+ "<field name=\"data\" type=\"object\"><field name=\"items\" type=\"array\"><items/></field>"
						+ "</field></body></response><response status=\"401\"/>"));

		String arrayPath = RESPONSE_PATH + "/success/body/field[1]/field[1]";
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "<item index=\"0\">"), arrayPath + "/item[1]", "field-part-removed"),
					tuple(lineOf(oldFile, "<item index=\"1\">"), arrayPath + "/item[2]", "field-part-removed"));
	}

	/**
	 * The object field {@code vm} of the request body has a child element that is not a field between its child fields
	 * {@code name} and {@code cpu}. The 2 child fields stay.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("childElementsThatAreNoField")
	void checkKeepsTheChildFieldsWithFieldPartRemovedWhenAnOldObjectFieldHasAChildElementThatIsNotAField(
			String element, String path) {
		String oldFile = oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "          <field name=\"vm\" type=\"object\">\n"
				+ "            <field name=\"name\" type=\"string\"/>\n"
				+ "            " + element + "\n"
				+ "            <field name=\"cpu\" type=\"integer\"/>\n"
				+ "          </field>\n"
				+ "        </body>\n");

		CheckResult result = assertConvertedTo(oldFile,
				convertedFile("", "<body contentType=\"application/json\" type=\"object\"><field name=\"vm\" "
						+ "type=\"object\"><field name=\"name\" type=\"string\"/><field name=\"cpu\" type=\"integer\"/>"
						+ "</field></body>"));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(
					tuple(lineOf(oldFile, element), REQUEST_PATH + "/body/field[1]" + path, "field-part-removed"));
	}

	static Stream<Arguments> childElementsThatAreNoField() {
		return Stream.of(arguments("<item index=\"0\"><field name=\"id\" type=\"integer\"/></item>", "/item[1]"),
				arguments("<example>web</example>", "/example"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("arrays")
	void checkGivesTheArrayItsItemsWhenTheOldArrayHasChildFieldsOrNone(String rule, String oldBody,
			String convertedBody) {
		CheckResult result = assertConvertedTo(oldFile("", "        " + oldBody + "\n"), convertedFile("", convertedBody));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> arrays() {
		String children = "<field name=\"street\" type=\"string\"/><field name=\"city\" type=\"string\"/>";
		return Stream.of(
				arguments("an array field with child fields",
						"<body data=\"raw\" format=\"json\" type=\"object\"><field name=\"addresses\" type=\"array\">"
								+ children + "</field></body>",
						"<body contentType=\"application/json\" type=\"object\"><field name=\"addresses\" type=\"array\">"
								+ "<items type=\"object\">" + children + "</items></field></body>"),
				arguments("an array body with child fields",
						"<body data=\"raw\" format=\"json\" type=\"array\">" + children + "</body>",
						"<body contentType=\"application/json\" type=\"array\"><items type=\"object\">" + children
								+ "</items></body>"),
				arguments("an array field without a child field and without a text",
						"<body data=\"raw\" format=\"json\" type=\"object\"><field name=\"tags\" type=\"array\"/></body>",
						"<body contentType=\"application/json\" type=\"object\"><field name=\"tags\" type=\"array\">"
								+ "<items/></field></body>"));
	}

	/** An empty part between 2 commas, or after the last comma, gives an indexed field without a default value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("arrayTexts")
	void checkGivesAnIndexedStringFieldForEachPartBetweenCommasWhenTheOldArrayFieldHasAText(String text,
			List<String> parts) {
		CheckResult result = assertConvertedTo(
				oldFile("", "", "        <success status=\"200\">\n"
						+ "          <body data=\"raw\" format=\"json\" type=\"object\">\n"
						+ "            <field name=\"units\" type=\"array\">" + text + "</field>\n"
						+ "          </body>\n"
						+ "        </success>\n", FAIL),
				convertedFile("", "", "<response status=\"200\"><body contentType=\"application/json\" type=\"object\">"
						+ "<field name=\"units\" type=\"array\">" + indexedFields(parts) + "<items/></field></body>"
						+ "</response><response status=\"401\"/>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> arrayTexts() {
		return Stream.of(arguments("a, b, c, d, f", List.of("a", " b", " c", " d", " f")),
				arguments("1 , 0002, sds 3ssd, 4,5", List.of("1 ", " 0002", " sds 3ssd", " 4", "5")),
				arguments("single", List.of("single")),
				arguments("a,,b", List.of("a", "", "b")),
				arguments("a,", List.of("a", "")));
	}

	/**
	 * The field {@code __oc__attributes} of {@code t:ticket} stands between its child fields {@code number} and
	 * {@code subject}, and the field {@code subject} of the type {@code string} has an empty {@code __oc__attributes}
	 * and the text {@code Printer} in {@code __oc__value}.
	 */
	@Test
	void checkGivesTheAttributesAndTheTextOfTheParentElementWhenTheOldXmlBodyHasOcAttributesAndOcValue() {
		CheckResult result = assertConvertedTo(oldFile("", "        <body data=\"raw\" format=\"xml\" type=\"object\">\n"
				+ "          <field name=\"t:ticket\" type=\"object\">\n"
				+ "            <field name=\"number\" type=\"integer\"/>\n"
				+ "            <field name=\"__oc__attributes\" type=\"object\">\n"
				+ "              <field name=\"id\" type=\"integer\">7</field>\n"
				+ "              <field name=\"xmlns:t\" type=\"string\">urn:example:ticket</field>\n"
				+ "            </field>\n"
				+ "            <field name=\"subject\" type=\"string\">\n"
				+ "              <field name=\"__oc__attributes\" type=\"object\"/>\n"
				+ "              <field name=\"__oc__value\" type=\"string\">Printer</field>\n"
				+ "            </field>\n"
				+ "          </field>\n"
				+ "        </body>\n"),
				convertedFile("", "<body contentType=\"application/xml\" type=\"object\">"
						+ "<field name=\"t:ticket\" type=\"object\">"
						+ "<field name=\"number\" type=\"integer\"/>"
						+ "<field name=\"@id\" type=\"integer\">7</field>"
						+ "<field name=\"@xmlns:t\" type=\"string\">urn:example:ticket</field>"
						+ "<field name=\"subject\" type=\"object\"><field name=\"#text\" type=\"string\">Printer</field>"
						+ "</field></field></body>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	@Test
	void checkKeepsTheFieldsOcAttributesAndOcValueWhenTheOldBodyIsNoXmlBody() {
		String fields = "<field name=\"ticket\" type=\"object\">"
				+ "<field name=\"__oc__attributes\" type=\"object\"><field name=\"id\" type=\"integer\"/></field>"
				+ "<field name=\"__oc__value\" type=\"string\"/></field>";

		assertConvertedTo(oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">" + fields + "</body>\n"),
				convertedFile("", "<body contentType=\"application/json\" type=\"object\">" + fields + "</body>"));
	}

	/**
	 * The XML reader of the check is not aware of namespaces, so the test reads the request of a real old file with
	 * namespaces in the converted element tree: the converted XML body has its namespaces as the attributes
	 * {@code @xmlns:soap} and {@code @xmlns}, at the place of each old {@code __oc__attributes}, the texts
	 * {@code #text}, the type {@code object} of {@code Filter}, and no field with a name that starts with
	 * {@code __oc__}. The header item {@code Content-Type} gives the media type, and only {@code Authorization} is a
	 * header.
	 */
	@Test
	void convertGivesTheXmlBodyWithItsNamespacesWhenTheOldOperationIsListMachinesOfIvanti() {
		XmlElement request = convert(IVANTI).child("operations").child("operation").child("request");

		XmlElement body = request.child("body");
		assertThat(body.attribute("contentType")).as("the media type of the body").isEqualTo("text/xml");
		assertThat(body.attribute("format")).as("the attribute format of the body").isNull();
		assertThat(body.attribute("data")).as("the attribute data of the body").isNull();
		assertThat(body.attribute("type")).as("the type of the body").isEqualTo("object");
		assertThat(fieldNames(body)).as("the top-level fields").containsExactly("soap:Envelope");
		XmlElement envelope = field(body, "soap:Envelope");
		assertThat(fieldNames(envelope)).as("the child fields of soap:Envelope")
			.containsExactly("soap:Header", "@xmlns:soap", "soap:Body");
		assertThat(field(envelope, "@xmlns:soap")).as("the namespace soap")
			.extracting(XmlElement::text, namespace -> namespace.attribute("type"))
			.containsExactly("http://schemas.xmlsoap.org/soap/envelope/", "string");
		assertThat(fieldNames(field(envelope, "soap:Header"))).as("the child fields of soap:Header")
			.containsExactly("#text");
		XmlElement listMachines = field(field(envelope, "soap:Body"), "ListMachines");
		assertThat(fieldNames(listMachines)).as("the child fields of ListMachines").containsExactly("@xmlns", "Filter");
		assertThat(field(listMachines, "@xmlns").text()).as("the default namespace")
			.isEqualTo("http://landesk.com/MBSDKService/MBSDK/");
		XmlElement filter = field(listMachines, "Filter");
		assertThat(filter.attribute("type")).as("the type of Filter").isEqualTo("object");
		assertThat(fieldNames(filter)).as("the child fields of Filter").containsExactly("#text");
		assertThat(field(filter, "#text").attribute("type")).as("the type of the text of Filter").isEqualTo("string");
		assertThat(allFieldNames(body)).as("the names of the fields of the body")
			.noneMatch(name -> name.startsWith("__oc__"));
		assertThat(request.child("header")).as("the old element header").isNull();
		assertThat(request.child("headers")).as("the headers of the request").isNotNull();
		assertThat(request.child("headers").children("header")).as("the headers of the request")
			.extracting(header -> header.attribute("name"), XmlElement::text)
			.containsExactly(tuple("Authorization", "{token}"));
	}

	/**
	 * The old operation {@code ListMachines} of the sample file as the sample file has it: the converted invoker is
	 * valid and equal to the expected file, and no part gives a warning. The XML body of its {@code fail} has no field,
	 * so the response 401 has no body.
	 */
	@Test
	void checkGivesAValidInvokerWithoutAWarningWhenTheOldOperationIsListMachinesOfIvanti() {
		CheckResult result = assertConvertedTo(IVANTI, IVANTI_CONVERTED);

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The {@code success} has the fields {@code id}, {@code jsonrpc} and {@code result}, and the {@code fail} with the
	 * same status 200 has {@code id}, {@code jsonrpc} and {@code error}, with 2 child fields. The 2 have the header item
	 * {@code Content-Type}.
	 */
	@Test
	void checkGivesOneResponseWithAnErrorConditionForTheFieldThatOnlyTheFailBodyHasWhenSuccessAndFailHaveTheSameStatus() {
		CheckResult result = assertConvertedTo(LegacyInvokerFiles.withSameStatus("1"),
				LegacyInvokerFiles.withSameStatusConverted("1"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * Only the {@code fail} body has the field {@code error-info} in the object {@code data}, which the 2 bodies have,
	 * and the array {@code errors} with a child field. The name {@code error-info} is no plain name of a path, so the
	 * path has it in brackets. The order of the error conditions is not a rule.
	 */
	@Test
	void checkGivesAnErrorConditionForEachFieldThatOnlyTheFailBodyHasWhenTheFieldIsNestedOrHasNoPlainName() {
		String successFields = "<field name=\"data\" type=\"object\"><field name=\"name\" type=\"string\"/></field>"
				+ "<field name=\"count\" type=\"integer\"/>";

		CheckResult result = assertConvertedTo(oldFile("", "", sameStatus("success", successFields),
				sameStatus("fail", "<field name=\"data\" type=\"object\"><field name=\"name\" type=\"string\"/>"
						+ "<field name=\"error-info\" type=\"string\"/></field>"
						+ "<field name=\"errors\" type=\"array\"><field name=\"message\" type=\"string\"/></field>"
						+ "<field name=\"count\" type=\"integer\"/>")),
				convertedFile("", "", "<response status=\"200\"><body contentType=\"application/json\" type=\"object\">"
						+ successFields + "</body>"
						+ "<errorIf path=\"body.$.data['error-info']\" exists=\"true\"/>"
						+ "<errorIf path=\"body.$.errors\" exists=\"true\"/></response>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/** The {@code success} has the header item {@code X-Request-Id}, and the {@code fail} has {@code X-Error-Code}. */
	@Test
	void checkKeepsTheSuccessHeadersWithoutTheFailHeadersWhenSuccessAndFailHaveTheSameStatus() {
		CheckResult result = assertConvertedTo(oldFile("", "", "        <success status=\"200\">\n"
				+ "          <header><item name=\"X-Request-Id\" type=\"string\">r1</item></header>\n"
				+ "          <body data=\"raw\" format=\"json\" type=\"object\"><field name=\"id\" type=\"integer\"/></body>\n"
				+ "        </success>\n", "        <fail status=\"200\">\n"
						+ "          <header><item name=\"X-Error-Code\" type=\"string\">E1</item></header>\n"
						+ "          <body data=\"raw\" format=\"json\" type=\"object\"><field name=\"error\" type=\"string\"/>"
						+ "</body>\n"
						+ "        </fail>\n"),
				convertedFile("", "", "<response status=\"200\"><headers><header name=\"X-Request-Id\">r1</header>"
						+ "</headers><body contentType=\"application/json\" type=\"object\">"
						+ "<field name=\"id\" type=\"integer\"/></body>"
						+ "<errorIf path=\"body.$.error\" exists=\"true\"/></response>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The response has the {@code success} body and no error condition, and the warning names the old {@code fail}.
	 * The child fields of an array are not compared, so an array that the 2 bodies have gives no error condition.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failsWithoutOwnField")
	void checkGivesErrorConditionNotFoundAtTheOldFailWhenSuccessAndFailHaveTheSameStatusAndNoFieldIsOnlyInTheFailBody(
			String rule, String successFields, String convertedSuccessFields, String fail) {
		String oldFile = oldFile("", "", sameStatus("success", successFields), fail);

		CheckResult result = assertConvertedTo(oldFile, convertedFile("", "",
				"<response status=\"200\"><body contentType=\"application/json\" type=\"object\">"
						+ convertedSuccessFields + "</body></response>"));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "<fail "), RESPONSE_PATH + "/fail", "error-condition-not-found"));
	}

	static Stream<Arguments> failsWithoutOwnField() {
		String idAndName = "<field name=\"id\" type=\"integer\"/><field name=\"name\" type=\"string\"/>";
		return Stream.of(
				arguments("a fail body with fields of the success body", idAndName, idAndName,
						sameStatus("fail", "<field name=\"id\" type=\"integer\"/>")),
				arguments("a fail without a body", idAndName, idAndName, "        <fail status=\"200\"/>\n"),
				arguments("another child field of an array that the 2 bodies have",
						"<field name=\"items\" type=\"array\"><field name=\"id\" type=\"integer\"/></field>",
						"<field name=\"items\" type=\"array\"><items type=\"object\"><field name=\"id\" type=\"integer\"/>"
								+ "</items></field>",
						sameStatus("fail", "<field name=\"items\" type=\"array\"><field name=\"id\" type=\"integer\"/>"
								+ "<field name=\"error\" type=\"string\"/></field>")));
	}

	/**
	 * The {@code success} and the {@code fail} have the status 404, which is no success status, and only the
	 * {@code fail} body has the field {@code error}. A response for an error status has no error condition, so the
	 * response has the {@code success} body without one, and the warning names the old {@code fail}.
	 */
	@Test
	void checkGivesErrorConditionNotFoundAtTheOldFailWhenSuccessAndFailHaveTheSameStatusThatIsNoSuccessStatus() {
		String successFields = "<field name=\"message\" type=\"string\"/>";
		String oldFile = oldFile("", "", sameStatus("success", "404", successFields),
				sameStatus("fail", "404", successFields + "<field name=\"error\" type=\"string\"/>"));

		CheckResult result = assertConvertedTo(oldFile, convertedFile("", "",
				"<response status=\"404\"><body contentType=\"application/json\" type=\"object\">" + successFields
						+ "</body></response>"));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "<fail "), RESPONSE_PATH + "/fail", "error-condition-not-found"));
	}

	/**
	 * The {@code success} and the {@code fail} have the status 200, so the response keeps the {@code success} body, and
	 * the {@code fail} body is no part of the converted invoker. The {@code fail} body has 2 fields {@code note} and an
	 * array field {@code list} with an element {@code item}, and the {@code success} body has 1 field {@code note} and
	 * the array {@code list} without child elements. Only the {@code fail} body has the field {@code error}, which gives
	 * the 1 error condition. The rules of the fields apply only to a body that the converted invoker keeps, so the
	 * {@code fail} body gives no warning.
	 */
	@Test
	void checkGivesNoWarningOfTheFieldRulesWhenOnlyTheFailBodyThatTheResponseDoesNotKeepHasTheirParts() {
		String successFields = "<field name=\"id\" type=\"integer\"/><field name=\"note\" type=\"string\"/>"
				+ "<field name=\"list\" type=\"array\"/>";
		String oldFile = oldFile("", "", sameStatus("success", successFields), sameStatus("fail",
				"<field name=\"id\" type=\"integer\"/><field name=\"note\" type=\"string\"/>"
						+ "<field name=\"note\" type=\"string\"/>"
						+ "<field name=\"list\" type=\"array\">"
						+ "<item index=\"0\"><field name=\"x\" type=\"string\"/></item></field>"
						+ "<field name=\"error\" type=\"string\"/>"));

		CheckResult result = assertConvertedTo(oldFile, convertedFile("", "",
				"<response status=\"200\"><body contentType=\"application/json\" type=\"object\">"
						+ "<field name=\"id\" type=\"integer\"/><field name=\"note\" type=\"string\"/>"
						+ "<field name=\"list\" type=\"array\"><items/></field></body>"
						+ "<errorIf path=\"body.$.error\" exists=\"true\"/></response>"));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The request body has {@value #MANY_FIELDS} fields with different names in 1 parent, in an old file below the
	 * default of the size limit, {@value #DEFAULT_MAX_SIZE_MB} MB. No field has the name of another field, so no field
	 * goes away, and the check gives no warning and no error. A search that compares each field with each later field of
	 * its parent does about 5 billion steps, and the bounds of 5 s and {@value #MAX_MANY_FIELDS_ALLOCATED_MB} MB refuse
	 * it. The check runs in the thread of the test, which the 2 bounds measure.
	 */
	@Test
	void checkGivesEachFieldWithoutAWarningWithinTheBoundsWhenAnOldBodyHasManyFieldsWithDifferentNames() {
		String fields = IntStream.range(0, MANY_FIELDS)
			.mapToObj(number -> "          <field name=\"f%05d\"/>".formatted(number))
			.collect(Collectors.joining("\n"));
		byte[] oldFile = oldFile("", "        <body data=\"raw\" format=\"json\" type=\"object\">\n" + fields + "\n"
				+ "        </body>\n").getBytes(StandardCharsets.UTF_8);
		assertThat(oldFile).as("the bytes of the old file").hasSizeLessThan(DEFAULT_MAX_SIZE_MB * 1_048_576);
		InvokerCheckService check = InvokerCheckRun.checkService(megabytes(DEFAULT_MAX_SIZE_MB));
		ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		assertThat(threads.isThreadAllocatedMemoryEnabled()).as("the count of the allocated bytes of a thread").isTrue();
		long allocatedBefore = threads.getCurrentThreadAllocatedBytes();

		CheckResult result = assertTimeout(Duration.ofSeconds(5), () -> check.check(oldFile));

		assertThat(threads.getCurrentThreadAllocatedBytes() - allocatedBefore).as("the bytes that the check allocated")
			.isLessThan(MAX_MANY_FIELDS_ALLOCATED_MB * 1_048_576L);
		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.converted()).as("the file is converted").isTrue();
		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
		assertThat(result.invoker().operations().getFirst().request().schema().fields()).as("the fields of the body")
			.hasSize(MANY_FIELDS);
	}

	/**
	 * The text of the old array field has {@value #ARRAY_PARTS} parts of 1 letter, so the converter adds
	 * {@value #ARRAY_PARTS} indexed fields, and the conversion adds more bytes to the XML form than the limit of
	 * {@value #ARRAY_PARTS_LIMIT} bytes: the conversion is too large, also when the old file has fewer bytes than the
	 * limit. Without a limit, the same file gives each indexed field.
	 */
	@Test
	void convertGivesATooLargeConversionWhenTheIndexedFieldsThatItAddsPassTheLimit() {
		String oldFile = oldFile("", "", "        <success status=\"200\">\n"
				+ "          <body data=\"raw\" format=\"json\" type=\"object\">\n"
				+ "            <field name=\"units\" type=\"array\">" + "a,".repeat(ARRAY_PARTS - 1) + "a</field>\n"
				+ "          </body>\n"
				+ "        </success>\n", FAIL);
		assertThat(oldFile.getBytes(StandardCharsets.UTF_8)).as("the bytes of the old file")
			.hasSizeLessThan((int) ARRAY_PARTS_LIMIT);

		Conversion limited = converter.convert(InvokerCheckRun.treeOf(oldFile), ARRAY_PARTS_LIMIT);
		Conversion unlimited = converter.convert(InvokerCheckRun.treeOf(oldFile), NO_LIMIT);

		assertThat(limited.tooLarge()).as("the conversion with the limit is too large").isTrue();
		assertThat(unlimited.tooLarge()).as("the conversion without a limit is too large").isFalse();
		XmlElement response = unlimited.invoker().child("operations").child("operation").child("responses")
			.child("response");
		assertThat(response.child("body").child("field").children("field")).as("the indexed fields of the array")
			.hasSize(ARRAY_PARTS)
			.allMatch(field -> field.attribute("index") != null, "with an index");
	}

	/**
	 * Compares the converted invoker with the invoker model of the expected file. The expected file is read first, so
	 * that an error in it does not look like an error of the converter.
	 *
	 * @return the check result of the old file
	 */
	private static CheckResult assertConvertedTo(String oldFile, String convertedFile) {
		Invoker expected = InvokerCheckRun.modelOf(convertedFile);

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.converted()).as("the file is converted").isTrue();
		assertThat(result.invoker()).as("the converted invoker")
			.usingRecursiveComparison()
			.ignoringCollectionOrderInFields("config")
			.ignoringCollectionOrderInFieldsMatchingRegexes(".*errorIfs")
			.isEqualTo(expected);
		return result;
	}

	/** @return the converted element tree of the old file, without a size limit */
	private XmlElement convert(String oldFile) {
		Conversion conversion = converter.convert(InvokerCheckRun.treeOf(oldFile), NO_LIMIT);
		assertThat(conversion.tooLarge()).as("the conversion is too large").isFalse();
		return conversion.invoker();
	}

	private static CheckResult check(String oldFile) {
		return CHECK.check(oldFile.getBytes(StandardCharsets.UTF_8));
	}

	private static SettingReader oneMegabyte() {
		return megabytes(1);
	}

	/** @return the settings with the size limit of the number of MB */
	private static SettingReader megabytes(int limit) {
		SettingReader settings = mock(SettingReader.class);
		given(settings.integer(InvokerConfig.MAX_SIZE_MB)).willReturn(limit);
		return settings;
	}

	/** @return the line, from 1, of the 1 line of the file that holds the part */
	private static int lineOf(String file, String part) {
		List<Integer> found = linesOf(file, part);
		assertThat(found).as("the lines with %s", part).hasSize(1);
		return found.getFirst();
	}

	/** @return the lines, from 1, of each line of the file that holds the part, in their order */
	private static List<Integer> linesOf(String file, String part) {
		List<String> lines = file.lines().toList();
		return IntStream.range(0, lines.size()).filter(i -> lines.get(i).contains(part)).mapToObj(i -> i + 1).toList();
	}

	/** @return the names of the child fields of a body or of a field, in their order */
	private static List<String> fieldNames(XmlElement parent) {
		return parent.children("field").stream().map(field -> field.attribute("name")).toList();
	}

	/** @return the 1 child field of a body or of a field with the name */
	private static XmlElement field(XmlElement parent, String name) {
		List<XmlElement> fields = parent.children("field")
			.stream()
			.filter(field -> name.equals(field.attribute("name")))
			.toList();
		assertThat(fields).as("the child fields with the name %s", name).hasSize(1);
		return fields.getFirst();
	}

	/** @return the names of each field below the element, also in {@code items}, in document order */
	private static List<String> allFieldNames(XmlElement element) {
		List<String> names = new ArrayList<>();
		for (XmlElement child : element.children()) {
			if (child.name().equals("field")) {
				names.add(child.attribute("name"));
			}
			names.addAll(allFieldNames(child));
		}
		return names;
	}

	/**
	 * @return the indexed fields of the type {@code string} with the parts as their default values, from the index 0;
	 *         an empty part gives an indexed field without a default value
	 */
	private static String indexedFields(List<String> parts) {
		StringBuilder fields = new StringBuilder();
		for (int i = 0; i < parts.size(); i++) {
			String part = parts.get(i);
			fields.append("<field index=\"").append(i).append("\" type=\"string\"");
			fields.append(part.isEmpty() ? "/>" : ">" + part + "</field>");
		}
		return fields.toString();
	}

	/**
	 * @param element {@code success} or {@code fail}
	 * @param fields  the fields of its JSON body
	 * @return an old {@code success} or {@code fail} with the status 200 and a JSON body of the type {@code object}
	 */
	private static String sameStatus(String element, String fields) {
		return sameStatus(element, "200", fields);
	}

	/**
	 * @param element {@code success} or {@code fail}
	 * @param status  the status of the element
	 * @param fields  the fields of its JSON body
	 * @return an old {@code success} or {@code fail} with the status and a JSON body of the type {@code object}
	 */
	private static String sameStatus(String element, String status, String fields) {
		return "        <" + element + " status=\"" + status + "\">\n"
				+ "          <body data=\"raw\" format=\"json\" type=\"object\">" + fields + "</body>\n"
				+ "        </" + element + ">\n";
	}

	/**
	 * @param items   the lines of the items after the public item {@code url} on the line 4
	 * @param request the old parts of the request after its method and its endpoint, for example a header and a body
	 * @return an old file with 1 operation {@code CreateVM}: POST <code>{url}/api/vm</code>, the success status 200 and
	 *         the fail status 401, without a body
	 */
	private static String oldFile(String items, String request) {
		return oldFile(items, request, SUCCESS, FAIL);
	}

	/**
	 * @param items   the lines of the items after the public item {@code url} on the line 4
	 * @param request the old parts of the request after its method and its endpoint
	 * @param success the old element {@code success}
	 * @param fail    the old element {@code fail}
	 * @return an old file with 1 operation {@code CreateVM}: POST <code>{url}/api/vm</code>
	 */
	private static String oldFile(String items, String request, String success, String fail) {
		return "<invoker>\n"
				+ "  <name>Legacy VM Desk</name>\n"
				+ "  <requiredData>\n"
				+ URL_ITEM
				+ items
				+ "  </requiredData>\n"
				+ "  <operations>\n"
				+ "    <operation name=\"CreateVM\" type=\"\">\n"
				+ "      <request>\n"
				+ "        <method>POST</method>\n"
				+ "        <endpoint>{url}/api/vm</endpoint>\n"
				+ request
				+ "      </request>\n"
				+ "      <response>\n"
				+ success
				+ fail
				+ "      </response>\n"
				+ "    </operation>\n"
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

	/**
	 * @param items   the lines of the items after the item {@code url}
	 * @param request the child elements of the request
	 * @return a file of format version 1 with the operation {@code CreateVM} and the responses 200 and 401 without a body
	 */
	private static String convertedFile(String items, String request) {
		return convertedFile(items, request, RESPONSES);
	}

	/**
	 * @param items     the lines of the items after the item {@code url}
	 * @param request   the child elements of the request
	 * @param responses the child elements of {@code responses}
	 * @return a file of format version 1 with the operation {@code CreateVM}: POST <code>{url}/api/vm</code>
	 */
	private static String convertedFile(String items, String request, String responses) {
		return "<invoker formatVersion=\"1\">\n"
				+ "  <name>Legacy VM Desk</name>\n"
				+ "  <config>\n"
				+ URL_ITEM_CONVERTED
				+ items
				+ "  </config>\n"
				+ "  <operations>\n"
				+ "    <operation id=\"CreateVM\" name=\"CreateVM\">\n"
				+ "      <request method=\"POST\" url=\"{url}/api/vm\">" + request + "</request>\n"
				+ "      <responses>" + responses + "</responses>\n"
				+ "    </operation>\n"
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

}
