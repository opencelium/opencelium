package io.opencelium.core.testsupport.fixture;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Invoker files for the tests of the check: a complete file with 2 operations, the same file with an exact size, a
 * file with 2 authentication steps, a file with an operation with paging, a file with each element and attribute of
 * the format, a file with a given depth, a file with a document type definition and a file with a wrong end tag, and
 * the JSON form of each valid file. For the tests of the download, valid files that together have each part of the
 * invoker format that the rules of equal content name: the escaped characters, a step reference as a lifetime, a
 * pagination of each target, and default values in each form of the XML. For the tests of the refusal rules, a file
 * with 4 rules, and each other file with the rules of a test. For the tests of the connectors, a file with
 * public, protected and private items, required flags and a default value with escapes, the file of the connector
 * test with the URL of its operation as a parameter, the file of the connector test with computed items, the file of
 * the connector test with a sequence of computed items of a given length, the file of the connector test with 2
 * authentication steps and the URL of 1 step as a parameter, and the file of the connector test with a chain of 2
 * authentication steps, each of the last 2 also with a lifetime of 1 or 2 step items. Each file except the file of
 * the default values is ASCII, so 1 character is 1 byte.
 */
public final class InvokerFiles {

	/** The value of the item {@code url} in the file with each part, the start of the URL of each operation. */
	public static final String DESK_URL = "https://desk.example.com";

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

	/**
	 * The JSON form of {@link #EXAMPLE}: each element {@code body} is the field {@code schema}, followed by its sample
	 * body in the field {@code body}, and the 2 error conditions are the array {@code errorIfs}.
	 */
	private static final String EXAMPLE_JSON_FORM = """
			{
			  "formatVersion": 1,
			  "name": "Example Desk",
			  "config": [
			    { "name": "url", "access": "public", "required": true, "value": "https://desk.example.com" },
			    { "name": "apiKey", "access": "protected", "required": true }
			  ],
			  "test": "getTicket",
			  "operations": [
			    {
			      "id": "getTicket",
			      "name": "Get a ticket",
			      "request": {
			        "method": "GET",
			        "url": "{url}/tickets/:ticketId",
			        "params": [
			          { "name": "ticketId", "in": "path", "type": "integer", "format": "int64", "value": 1 }
			        ],
			        "headers": [
			          { "name": "X-Api-Key", "value": "{apiKey}" }
			        ]
			      },
			      "responses": [
			        {
			          "status": "200",
			          "schema": {
			            "contentType": "application/json",
			            "fields": [
			              { "name": "id", "type": "integer", "format": "int64" },
			              { "name": "labels", "type": "array", "items": { "type": "string" } }
			            ]
			          },
			          "body": { "id": null, "labels": [ null ] },
			          "errorIfs": [
			            { "path": "body.$.error", "exists": true },
			            { "contains": "Invalid session" }
			          ]
			        }
			      ]
			    },
			    {
			      "id": "createTicket",
			      "name": "Create a ticket",
			      "request": {
			        "method": "POST",
			        "url": "{url}/tickets",
			        "schema": {
			          "contentType": "application/json",
			          "fields": [
			            { "name": "subject", "type": "string", "required": true },
			            { "name": "priority", "type": "integer", "value": 3 }
			          ]
			        },
			        "body": { "subject": null, "priority": 3 }
			      },
			      "responses": [ { "status": "201" } ]
			    }
			  ]
			}
			""";

	/**
	 * The example file of the authentication: 2 authentication steps without a name, private items whose text is a
	 * step reference, a step item with a lifetime, and the test operation, which uses that step item. The lines:
	 * <ul>
	 * <li>4 to 9: the items {@code url}, {@code username}, {@code password}, {@code sessionID}, {@code group} and
	 * {@code token}.</li>
	 * <li>12 to 20: the step {@code method-A}, with its request on the line 13, the form body on the line 14, its 2
	 * fields on the lines 15 and 16, and its responses on the line 19.</li>
	 * <li>21 to 27: the step {@code method-B}, with its request on the line 22, its header on the line 23, its JSON
	 * body with 1 field on the line 24, and its response with 1 error condition on the line 26.</li>
	 * <li>30 to 35: the operation {@code getUsers}.</li>
	 * </ul>
	 */
	private static final String AUTHENTICATION_EXAMPLE = """
			<invoker formatVersion="1">
			  <name>Example Token Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			    <item name="username" access="protected" required="true"/>
			    <item name="password" access="protected" required="true"/>
			    <item name="sessionID" access="private">{#method-A.body.$.sessionID}</item>
			    <item name="group" access="private">{#method-A.body.$.admin}</item>
			    <item name="token" access="private" lifetime="3600">{#method-B.header.$.Authorization}</item>
			  </config>
			  <authentication>
			    <operation id="method-A">
			      <request method="POST" url="{url}/oauth2/token">
			        <body contentType="application/x-www-form-urlencoded">
			          <field name="username">{username}</field>
			          <field name="password">{password}</field>
			        </body>
			      </request>
			      <responses><response status="200"/></responses>
			    </operation>
			    <operation id="method-B">
			      <request method="POST" url="{url}/oauth2/token">
			        <headers><header name="sessionID">{sessionID}</header></headers>
			        <body contentType="application/json"><field name="grant_type">{group}</field></body>
			      </request>
			      <responses><response status="200"><errorIf path="body.$.error" exists="true"/></response></responses>
			    </operation>
			  </authentication>
			  <operations test="getUsers">
			    <operation id="getUsers" name="Get users">
			      <request method="GET" url="{url}/users">
			        <headers><header name="Authorization">{token}</header></headers>
			      </request>
			      <responses><response status="200"/></responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * The JSON form of {@link #AUTHENTICATION_EXAMPLE}: the array {@code authentication} holds the 2 steps as
	 * operations, each private item gives its text in the field {@code value}, and the lifetime of a whole number of
	 * seconds is a number.
	 */
	private static final String AUTHENTICATION_EXAMPLE_JSON_FORM = """
			{
			  "formatVersion": 1,
			  "name": "Example Token Desk",
			  "config": [
			    { "name": "url", "access": "public", "required": true },
			    { "name": "username", "access": "protected", "required": true },
			    { "name": "password", "access": "protected", "required": true },
			    { "name": "sessionID", "access": "private", "value": "{#method-A.body.$.sessionID}" },
			    { "name": "group", "access": "private", "value": "{#method-A.body.$.admin}" },
			    { "name": "token", "access": "private", "lifetime": 3600, "value": "{#method-B.header.$.Authorization}" }
			  ],
			  "authentication": [
			    {
			      "id": "method-A",
			      "request": {
			        "method": "POST",
			        "url": "{url}/oauth2/token",
			        "schema": {
			          "contentType": "application/x-www-form-urlencoded",
			          "fields": [
			            { "name": "username", "value": "{username}" },
			            { "name": "password", "value": "{password}" }
			          ]
			        },
			        "body": { "username": "{username}", "password": "{password}" }
			      },
			      "responses": [ { "status": "200" } ]
			    },
			    {
			      "id": "method-B",
			      "request": {
			        "method": "POST",
			        "url": "{url}/oauth2/token",
			        "headers": [ { "name": "sessionID", "value": "{sessionID}" } ],
			        "schema": {
			          "contentType": "application/json",
			          "fields": [ { "name": "grant_type", "value": "{group}" } ]
			        },
			        "body": { "grant_type": "{group}" }
			      },
			      "responses": [
			        { "status": "200", "errorIfs": [ { "path": "body.$.error", "exists": true } ] }
			      ]
			    }
			  ],
			  "test": "getUsers",
			  "operations": [
			    {
			      "id": "getUsers",
			      "name": "Get users",
			      "request": {
			        "method": "GET",
			        "url": "{url}/users",
			        "headers": [ { "name": "Authorization", "value": "{token}" } ]
			      },
			      "responses": [ { "status": "200" } ]
			    }
			  ]
			}
			""";

	/**
	 * The example file of the paging: the operation {@code searchIssues} gets a list of issues in pages, with the
	 * paging kind {@code offset} and its target, the query parameter {@code startAt}. The operation
	 * {@code listProjects} has no pagination. The lines:
	 * <ul>
	 * <li>7 to 18: the operation {@code searchIssues}, with its request on the line 8, its parameters on the lines 10
	 * and 11, and its pagination on the line 14.</li>
	 * <li>19 to 24: the operation {@code listProjects}.</li>
	 * </ul>
	 */
	private static final String PAGINATION_EXAMPLE = """
			<invoker formatVersion="1">
			  <name>Example Issue Tracker</name>
			  <config>
			    <item name="url" access="public" required="true">https://tracker.example.com</item>
			  </config>
			  <operations test="searchIssues">
			    <operation id="searchIssues" name="Search issues">
			      <request method="GET" url="{url}/rest/api/3/search">
			        <params>
			          <param name="startAt" in="query" type="integer">0</param>
			          <param name="maxResults" in="query" type="integer">50</param>
			        </params>
			      </request>
			      <pagination kind="offset" param="startAt" items="body.$.issues" total="body.$.total"/>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			    <operation id="listProjects" name="List projects">
			      <request method="GET" url="{url}/rest/api/3/project"/>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * The JSON form of {@link #PAGINATION_EXAMPLE}: the pagination is an object of its operation, with a field for each
	 * attribute of the file, and an operation without a pagination has no field {@code pagination}.
	 */
	private static final String PAGINATION_EXAMPLE_JSON_FORM = """
			{
			  "formatVersion": 1,
			  "name": "Example Issue Tracker",
			  "config": [
			    { "name": "url", "access": "public", "required": true, "value": "https://tracker.example.com" }
			  ],
			  "test": "searchIssues",
			  "operations": [
			    {
			      "id": "searchIssues",
			      "name": "Search issues",
			      "request": {
			        "method": "GET",
			        "url": "{url}/rest/api/3/search",
			        "params": [
			          { "name": "startAt", "in": "query", "type": "integer", "value": 0 },
			          { "name": "maxResults", "in": "query", "type": "integer", "value": 50 }
			        ]
			      },
			      "pagination": { "kind": "offset", "param": "startAt", "items": "body.$.issues", "total": "body.$.total" },
			      "responses": [ { "status": "200" } ]
			    },
			    {
			      "id": "listProjects",
			      "name": "List projects",
			      "request": { "method": "GET", "url": "{url}/rest/api/3/project" },
			      "responses": [ { "status": "200" } ]
			    }
			  ]
			}
			""";

	/**
	 * A valid file with each element and each attribute of the format at least once, except the pagination, with an XML
	 * declaration, a comment, an entity and a CDATA section. {@link #paginationExample()} has a pagination. It has a
	 * body of each kind: JSON, GraphQL, XML with attributes, a namespace with a prefix, a text of an element and a
	 * named indexed field, multipart with a file, and text. Its arrays have items and indexed fields. It has 1
	 * authentication step with a name, a computed item with {@code encode} that the step uses, and a step item with a
	 * lifetime. {@code %1$s} is the place of a text in each part that can hold a free text: a name, an ID, a value, a
	 * path and a text of an element. The ID of the step has no {@code %1$s}, because the step reference of the step
	 * item holds it, and a step reference has no free text.
	 */
	private static final String EACH_PART = """
			<?xml version="1.0" encoding="UTF-8"?>
			<invoker formatVersion="1">
			  <!-- Each element and each attribute of the format, at least once. -->
			  <name>Every Part Desk%1$s</name>
			  <description>An invoker with each part of the format%1$s</description>
			  <hint>Ask the desk admin &amp; the owner%1$s</hint>
			  <license><![CDATA[Apache-2.0 <see LICENSE>]]>%1$s</license>
			  <tags>
			    <tag>support%1$s</tag>
			    <tag>tickets</tag>
			  </tags>
			  <config>
			    <item name="url" access="public" required="true">https://desk.example.com</item>
			    <item name="apiKey" access="protected" required="true"/>
			    <item name="tenant%1$s" access="private" encode="base64">{apiKey}:desk%1$s</item>
			    <item name="session" access="private" lifetime="1800">{#login.body.$.session}</item>
			  </config>
			  <authentication>
			    <operation id="login" name="Log in%1$s">
			      <description>Gets a session%1$s</description>
			      <request method="POST" url="{url}/login">
			        <headers>
			          <header name="Authorization" required="true">Basic {tenant%1$s}</header>
			        </headers>
			        <body contentType="application/json">
			          <field name="client" type="string" required="true">desk%1$s</field>
			        </body>
			      </request>
			      <responses>
			        <response status="200">
			          <body contentType="application/json">
			            <field name="session" type="string"/>
			          </body>
			          <errorIf path="body.$.error" exists="true"/>
			        </response>
			      </responses>
			    </operation>
			  </authentication>
			  <operations test="listTickets%1$s">
			    <operation id="listTickets%1$s" name="List the tickets%1$s">
			      <description>Gives 1 page of tickets%1$s</description>
			      <request method="GET" url="{url}/tickets%1$s">
			        <params>
			          <param name="limit" in="query" type="integer" format="int32" required="true">50</param>
			          <param name="ids" in="query" type="array" style="form" explode="false">
			            <items type="integer" format="int64"/>
			          </param>
			          <param name="open" in="query" type="boolean">true</param>
			          <param name="ratio" in="query" type="number" format="double">0.5</param>
			          <param name="code%1$s" in="query" type="string">007%1$s</param>
			        </params>
			        <headers>
			          <header name="X-Api-Key" required="true">{apiKey}%1$s</header>
			          <header name="X-Trace%1$s"/>
			        </headers>
			      </request>
			      <responses>
			        <response status="200">
			          <headers>
			            <header name="X-Request-Id"/>
			          </headers>
			          <body contentType="application/json">
			            <field name="tickets" type="array">
			              <items type="object">
			                <field name="id" type="integer" format="int64" required="true"/>
			                <field name="closedAt%1$s" type="string" format="date-time" nullable="true"/>
			              </items>
			            </field>
			            <field name="pair" type="array">
			              <field index="0" type="string"/>
			              <field index="1" type="integer"/>
			              <items type="boolean"/>
			            </field>
			          </body>
			          <errorIf path="body.$.status%1$s" equals="failed%1$s"/>
			          <errorIf path="header.$.cookies.session" exists="false"/>
			          <errorIf path="body.$.message" contains="expired%1$s"/>
			        </response>
			        <response status="4XX">
			          <body contentType="text/plain"/>
			        </response>
			        <response status="default">
			          <body contentType="application/json" type="array">
			            <items type="object">
			              <field name="code%1$s" type="string"/>
			            </items>
			          </body>
			        </response>
			      </responses>
			    </operation>
			    <operation id="addNote%1$s" name="Add a note%1$s">
			      <request method="POST" url="{url}/tickets/:ticketId/notes">
			        <params>
			          <param name="ticketId" in="path" type="integer" format="int64"/>
			        </params>
			        <body contentType="application/json" graphql="false">
			          <field name="text" type="string" required="true">Note%1$s</field>
			          <field name="internal" type="boolean">false</field>
			          <field name="author" type="object">
			            <field name="id" type="string"/>
			          </field>
			        </body>
			      </request>
			      <responses>
			        <response status="201"/>
			      </responses>
			    </operation>
			    <operation id="searchTickets%1$s" name="Search the tickets%1$s">
			      <request method="POST" url="{url}/graphql">
			        <body contentType="application/json" graphql="true">
			          <field name="query" type="string" required="true">query { tickets { id } }%1$s</field>
			          <field name="variables" type="object">
			            <field name="state" type="string">open%1$s</field>
			          </field>
			        </body>
			      </request>
			      <responses>
			        <response status="200">
			          <body contentType="application/json">
			            <field name="data" type="object"/>
			          </body>
			        </response>
			      </responses>
			    </operation>
			    <operation id="attachFile%1$s" name="Attach a file%1$s">
			      <request method="POST" url="{url}/tickets/:ticketId/files">
			        <params>
			          <param name="ticketId" in="path" type="integer" format="int64"/>
			        </params>
			        <body contentType="multipart/form-data">
			          <field name="file%1$s" type="string" format="binary" required="true"/>
			          <field name="comment" type="string">Upload%1$s</field>
			        </body>
			      </request>
			      <responses>
			        <response status="201">
			          <body contentType="application/xml">
			            <field name="p:receipt" type="object">
			              <field name="@xmlns:p" type="string">urn:example:desk</field>
			              <field name="@id%1$s" type="string"/>
			              <field name="p:file" type="array">
			                <field name="p:file" index="0" type="object">
			                  <field name="@size" type="integer">0</field>
			                  <field name="#text" type="string">first%1$s</field>
			                </field>
			                <items type="object">
			                  <field name="#text" type="string"/>
			                </items>
			              </field>
			            </field>
			          </body>
			        </response>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/** The JSON form of {@link #EACH_PART}, with the same place {@code %1$s} of a text. */
	private static final String EACH_PART_JSON_FORM = """
			{
			  "formatVersion": 1,
			  "name": "Every Part Desk%1$s",
			  "description": "An invoker with each part of the format%1$s",
			  "hint": "Ask the desk admin & the owner%1$s",
			  "license": "Apache-2.0 <see LICENSE>%1$s",
			  "tags": [ "support%1$s", "tickets" ],
			  "config": [
			    { "name": "url", "access": "public", "required": true, "value": "https://desk.example.com" },
			    { "name": "apiKey", "access": "protected", "required": true },
			    { "name": "tenant%1$s", "access": "private", "encode": "base64", "value": "{apiKey}:desk%1$s" },
			    { "name": "session", "access": "private", "lifetime": 1800, "value": "{#login.body.$.session}" }
			  ],
			  "authentication": [
			    {
			      "id": "login",
			      "name": "Log in%1$s",
			      "description": "Gets a session%1$s",
			      "request": {
			        "method": "POST",
			        "url": "{url}/login",
			        "headers": [ { "name": "Authorization", "required": true, "value": "Basic {tenant%1$s}" } ],
			        "schema": {
			          "contentType": "application/json",
			          "fields": [ { "name": "client", "type": "string", "required": true, "value": "desk%1$s" } ]
			        },
			        "body": { "client": "desk%1$s" }
			      },
			      "responses": [
			        {
			          "status": "200",
			          "schema": { "contentType": "application/json", "fields": [ { "name": "session", "type": "string" } ] },
			          "body": { "session": null },
			          "errorIfs": [ { "path": "body.$.error", "exists": true } ]
			        }
			      ]
			    }
			  ],
			  "test": "listTickets%1$s",
			  "operations": [
			    {
			      "id": "listTickets%1$s",
			      "name": "List the tickets%1$s",
			      "description": "Gives 1 page of tickets%1$s",
			      "request": {
			        "method": "GET",
			        "url": "{url}/tickets%1$s",
			        "params": [
			          { "name": "limit", "in": "query", "type": "integer", "format": "int32", "required": true, "value": 50 },
			          { "name": "ids", "in": "query", "type": "array", "style": "form", "explode": false,
			            "items": { "type": "integer", "format": "int64" } },
			          { "name": "open", "in": "query", "type": "boolean", "value": true },
			          { "name": "ratio", "in": "query", "type": "number", "format": "double", "value": 0.5 },
			          { "name": "code%1$s", "in": "query", "type": "string", "value": "007%1$s" }
			        ],
			        "headers": [
			          { "name": "X-Api-Key", "required": true, "value": "{apiKey}%1$s" },
			          { "name": "X-Trace%1$s" }
			        ]
			      },
			      "responses": [
			        {
			          "status": "200",
			          "headers": [ { "name": "X-Request-Id" } ],
			          "schema": {
			            "contentType": "application/json",
			            "fields": [
			              { "name": "tickets", "type": "array", "items": { "type": "object", "fields": [
			                { "name": "id", "type": "integer", "format": "int64", "required": true },
			                { "name": "closedAt%1$s", "type": "string", "format": "date-time", "nullable": true }
			              ] } },
			              { "name": "pair", "type": "array",
			                "fields": [ { "index": 0, "type": "string" }, { "index": 1, "type": "integer" } ],
			                "items": { "type": "boolean" } }
			            ]
			          },
			          "body": { "tickets": [ { "id": null, "closedAt%1$s": null } ], "pair": [ null, null, null ] },
			          "errorIfs": [
			            { "path": "body.$.status%1$s", "equals": "failed%1$s" },
			            { "path": "header.$.cookies.session", "exists": false },
			            { "path": "body.$.message", "contains": "expired%1$s" }
			          ]
			        },
			        { "status": "4XX", "schema": { "contentType": "text/plain" } },
			        {
			          "status": "default",
			          "schema": {
			            "contentType": "application/json",
			            "type": "array",
			            "items": { "type": "object", "fields": [ { "name": "code%1$s", "type": "string" } ] }
			          },
			          "body": [ { "code%1$s": null } ]
			        }
			      ]
			    },
			    {
			      "id": "addNote%1$s",
			      "name": "Add a note%1$s",
			      "request": {
			        "method": "POST",
			        "url": "{url}/tickets/:ticketId/notes",
			        "params": [ { "name": "ticketId", "in": "path", "type": "integer", "format": "int64" } ],
			        "schema": {
			          "contentType": "application/json",
			          "graphql": false,
			          "fields": [
			            { "name": "text", "type": "string", "required": true, "value": "Note%1$s" },
			            { "name": "internal", "type": "boolean", "value": false },
			            { "name": "author", "type": "object", "fields": [ { "name": "id", "type": "string" } ] }
			          ]
			        },
			        "body": { "text": "Note%1$s", "internal": false, "author": { "id": null } }
			      },
			      "responses": [ { "status": "201" } ]
			    },
			    {
			      "id": "searchTickets%1$s",
			      "name": "Search the tickets%1$s",
			      "request": {
			        "method": "POST",
			        "url": "{url}/graphql",
			        "schema": {
			          "contentType": "application/json",
			          "graphql": true,
			          "fields": [
			            { "name": "query", "type": "string", "required": true, "value": "query { tickets { id } }%1$s" },
			            { "name": "variables", "type": "object",
			              "fields": [ { "name": "state", "type": "string", "value": "open%1$s" } ] }
			          ]
			        },
			        "body": { "query": "query { tickets { id } }%1$s", "variables": { "state": "open%1$s" } }
			      },
			      "responses": [
			        {
			          "status": "200",
			          "schema": { "contentType": "application/json", "fields": [ { "name": "data", "type": "object" } ] },
			          "body": { "data": {} }
			        }
			      ]
			    },
			    {
			      "id": "attachFile%1$s",
			      "name": "Attach a file%1$s",
			      "request": {
			        "method": "POST",
			        "url": "{url}/tickets/:ticketId/files",
			        "params": [ { "name": "ticketId", "in": "path", "type": "integer", "format": "int64" } ],
			        "schema": {
			          "contentType": "multipart/form-data",
			          "fields": [
			            { "name": "file%1$s", "type": "string", "format": "binary", "required": true },
			            { "name": "comment", "type": "string", "value": "Upload%1$s" }
			          ]
			        },
			        "body": { "file%1$s": null, "comment": "Upload%1$s" }
			      },
			      "responses": [
			        {
			          "status": "201",
			          "schema": {
			            "contentType": "application/xml",
			            "fields": [
			              { "name": "p:receipt", "type": "object", "fields": [
			                { "name": "@xmlns:p", "type": "string", "value": "urn:example:desk" },
			                { "name": "@id%1$s", "type": "string" },
			                { "name": "p:file", "type": "array",
			                  "fields": [ { "name": "p:file", "index": 0, "type": "object", "fields": [
			                    { "name": "@size", "type": "integer", "value": 0 },
			                    { "name": "#text", "type": "string", "value": "first%1$s" }
			                  ] } ],
			                  "items": { "type": "object", "fields": [ { "name": "#text", "type": "string" } ] } }
			              ] }
			            ]
			          },
			          "body": {
			            "p:receipt": {
			              "@xmlns:p": "urn:example:desk",
			              "@id%1$s": null,
			              "p:file": [ { "@size": 0, "#text": "first%1$s" }, { "#text": null } ]
			            }
			          }
			        }
			      ]
			    }
			  ]
			}
			""";

	/**
	 * A valid file with the escaped characters <code>\{</code> and <code>\:</code>: in the text of a public item, in the
	 * URL after the name of a path parameter, in the default value of a query parameter and in the value of a header.
	 */
	private static final String ESCAPED_CHARACTERS = """
			<invoker formatVersion="1">
			  <name>Escape Desk</name>
			  <config>
			    <item name="url" access="public" required="true">https://desk.example.com</item>
			    <item name="greeting" access="public">Hello \\{name} at 10\\:30</item>
			    <item name="apiKey" access="protected" required="true"/>
			  </config>
			  <operations test="getTicket">
			    <operation id="getTicket" name="Get a ticket">
			      <request method="GET" url="{url}/tickets/:ticketId\\:close">
			        <params>
			          <param name="ticketId" in="path" type="integer" format="int64">1</param>
			          <param name="filter" in="query" type="string">state\\:open \\{raw}</param>
			        </params>
			        <headers>
			          <header name="X-Api-Key">\\{apiKey} {apiKey}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * A valid file for the tests of the connectors, with an item of each access. The public items: {@code url},
	 * required, with the default value {@code https://desk.example.com}; {@code label}, with the default value
	 * <code>Desk \{eu\:1}</code>; {@code team}, without a default value; {@code api.version}, with the default value
	 * {@code v2}. The protected items: {@code apiKey}, required; {@code $secret}. The private item:
	 * {@code authorization}, computed from {@code apiKey}.
	 */
	private static final String CONNECTOR_EXAMPLE = """
			<invoker formatVersion="1">
			  <name>Connector Desk</name>
			  <config>
			    <item name="url" access="public" required="true">https://desk.example.com</item>
			    <item name="apiKey" access="protected" required="true"/>
			    <item name="label" access="public" required="false">Desk \\{eu\\:1}</item>
			    <item name="team" access="public"/>
			    <item name="api.version" access="public">v2</item>
			    <item name="$secret" access="protected"/>
			    <item name="authorization" access="private">Bearer {apiKey}</item>
			  </config>
			  <operations test="getTicket">
			    <operation id="getTicket" name="Get a ticket">
			      <request method="GET" url="{url}/tickets">
			        <headers>
			          <header name="Authorization">{authorization}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * The invoker file of the connector test, with the URL of the operation in {@code %1$s}, the attribute {@code test}
	 * of the element {@code operations} in {@code %2$s}, and more items of the config in {@code %3$s}.
	 */
	private static final String STATUS_DESK = """
			<invoker formatVersion="1">
			  <name>Status Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			    <item name="apiKey" access="protected" required="true"/>%3$s
			  </config>
			  <operations%2$s>
			    <operation id="getStatus" name="Get the status">
			      <request method="GET" url="%1$s">
			        <headers>
			          <header name="X-Api-Key">{apiKey}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * The invoker file of the connector test with a sequence of computed items, with the items of the sequence in
	 * {@code %1$s}: see {@link #computedItemSequence(int)}.
	 */
	private static final String SEQUENCE_DESK = """
			<invoker formatVersion="1">
			  <name>Sequence Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			    <item name="username" access="public" required="true"/>
			    <item name="password" access="protected" required="true"/>%1$s
			  </config>
			  <operations test="getStatus">
			    <operation id="getStatus" name="Get the status">
			      <request method="GET" url="{url}/status">
			        <headers>
			          <header name="Authorization">Basic {link1}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/** The invoker file of the connector test with 2 computed items: see {@link #basicDesk()}. */
	private static final String BASIC_DESK = """
			<invoker formatVersion="1">
			  <name>Basic Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			    <item name="username" access="public" required="true"/>
			    <item name="password" access="protected" required="true"/>
			    <item name="realm" access="public"/>
			    <item name="basicAuth" access="private" encode="base64">{username}:{password}</item>
			    <item name="account" access="private">{username}@{realm}</item>
			  </config>
			  <operations test="getStatus">
			    <operation id="getStatus" name="Get the status">
			      <request method="GET" url="{url}/status">
			        <headers>
			          <header name="Authorization">Basic {basicAuth}</header>
			          <header name="X-Account">{account}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * The invoker file of the connector test with 2 authentication steps, with the URL of the step {@code login} in
	 * {@code %1$s}: see {@link #tokenDesk(String)}.
	 */
	private static final String TOKEN_DESK = """
			<invoker formatVersion="1">
			  <name>Token Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			    <item name="clientSecret" access="protected" required="true"/>
			    <item name="accessToken" access="private">{#login.body.$.access_token}</item>
			    <item name="adminToken" access="private">{#adminLogin.body.$.access_token}</item>
			  </config>
			  <authentication>
			    <operation id="login" name="Get a token">
			      <request method="POST" url="%1$s">
			        <headers>
			          <header name="X-Client-Secret">{clientSecret}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200">
			          <errorIf path="body.$.error" exists="true"/>
			        </response>
			      </responses>
			    </operation>
			    <operation id="adminLogin" name="Get an admin token">
			      <request method="POST" url="{url}/admin/token">
			        <headers>
			          <header name="X-Client-Secret">{clientSecret}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </authentication>
			  <operations test="getStatus">
			    <operation id="getStatus" name="Get the status">
			      <request method="GET" url="{url}/status">
			        <headers>
			          <header name="Authorization">Bearer {accessToken}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			    <operation id="deleteTickets" name="Delete the tickets">
			      <request method="DELETE" url="{url}/tickets">
			        <headers>
			          <header name="Authorization">Bearer {adminToken}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="204"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/** The invoker file of the connector test with a chain of 2 authentication steps: see {@link #chainDesk()}. */
	private static final String CHAIN_DESK = """
			<invoker formatVersion="1">
			  <name>Chain Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			    <item name="clientSecret" access="protected" required="true"/>
			    <item name="sessionId" access="private">{#login.body.$.session}</item>
			    <item name="accessToken" access="private">{#exchange.body.$.access_token}</item>
			    <item name="bearer" access="private">Bearer {accessToken}</item>
			  </config>
			  <authentication>
			    <operation id="exchange" name="Exchange the session">
			      <request method="POST" url="{url}/oauth/token">
			        <headers>
			          <header name="X-Session">{sessionId}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			    <operation id="login" name="Log in">
			      <request method="POST" url="{url}/oauth/login">
			        <headers>
			          <header name="X-Client-Secret">{clientSecret}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </authentication>
			  <operations test="getStatus">
			    <operation id="getStatus" name="Get the status">
			      <request method="GET" url="{url}/status">
			        <headers>
			          <header name="Authorization">{bearer}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * A valid file with a pagination of each paging kind and each target: {@code offset} and {@code page} with a query
	 * parameter, {@code cursor} with a header and with a field of a GraphQL body, and {@code link} without a target.
	 */
	private static final String PAGINATION_TARGETS = """
			<invoker formatVersion="1">
			  <name>Paging Target Desk</name>
			  <config>
			    <item name="url" access="public" required="true">https://desk.example.com</item>
			  </config>
			  <operations>
			    <operation id="searchIssues" name="Search issues">
			      <request method="GET" url="{url}/rest/api/3/search">
			        <params>
			          <param name="startAt" in="query" type="integer">0</param>
			        </params>
			      </request>
			      <pagination kind="offset" param="startAt" items="body.$.issues" total="body.$.total"/>
			      <responses><response status="200"/></responses>
			    </operation>
			    <operation id="listProjects" name="List projects">
			      <request method="GET" url="{url}/projects">
			        <params><param name="page" in="query" type="integer">1</param></params>
			      </request>
			      <pagination kind="page" param="page" items="body.$.values" more="body.$.hasMore"/>
			      <responses><response status="200"/></responses>
			    </operation>
			    <operation id="listDocuments" name="List documents">
			      <request method="GET" url="{url}/docs">
			        <headers><header name="x-ms-continuation"/></headers>
			      </request>
			      <pagination kind="cursor" header="x-ms-continuation" next="header.$.x-ms-continuation"
			          items="body.$.Documents"/>
			      <responses><response status="200"/></responses>
			    </operation>
			    <operation id="listRepositories" name="List repositories">
			      <request method="POST" url="{url}/graphql">
			        <body contentType="application/json" graphql="true">
			          <field name="query" type="string"/>
			          <field name="variables" type="object">
			            <field name="after" type="string"/>
			          </field>
			        </body>
			      </request>
			      <pagination kind="cursor" field="variables.after"
			          next="body.$.data.viewer.repositories.pageInfo.endCursor"
			          more="body.$.data.viewer.repositories.pageInfo.hasNextPage"
			          items="body.$.data.viewer.repositories.nodes"/>
			      <responses><response status="200"/></responses>
			    </operation>
			    <operation id="listUsers" name="List users">
			      <request method="GET" url="{url}/users"/>
			      <pagination kind="link" next="header.$.link.next" items="body.$"/>
			      <responses><response status="200"/></responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * A valid file with default values and texts in each form that the XML gives: spaces around and inside a text, new
	 * lines as characters and as character references, a carriage return, CDATA sections, entity references, character
	 * references, and characters outside ASCII, also outside the Basic Multilingual Plane. The typed default values
	 * have a sign and spaces around them. The attributes of the error conditions have a tab, a new line, a carriage
	 * return, quotation marks and the characters of markup.
	 */
	private static final String DEFAULT_VALUES = """
			<?xml version="1.0" encoding="UTF-8"?>
			<invoker formatVersion="1">
			  <name>Default Value Desk</name>
			  <config>
			    <item name="url" access="public" required="true">https://desk.example.com</item>
			    <item name="greeting" access="public">  Grüezi  mitenand  </item>
			  </config>
			  <operations test="listTickets">
			    <operation id="listTickets" name="List the tickets">
			      <request method="GET" url="{url}/tickets">
			        <params>
			          <param name="state" in="query" type="string"> open  and  new </param>
			          <param name="limit" in="query" type="integer"> +50 </param>
			          <param name="ratio" in="query" type="number">+0.50</param>
			          <param name="open" in="query" type="boolean"> true </param>
			        </params>
			      </request>
			      <responses>
			        <response status="200">
			          <errorIf path="body.$.error" equals="tab&#9;line&#10;return&#13;end"/>
			          <errorIf contains="say &quot;no&quot; &amp; &lt;stop&gt; &apos;now&apos;"/>
			        </response>
			      </responses>
			    </operation>
			    <operation id="addNote" name="Add a note">
			      <request method="POST" url="{url}/notes">
			        <body contentType="application/json">
			          <field name="lines" type="string">first line
			            second line&#13;&#10;third line</field>
			          <field name="markup" type="string"><![CDATA[<b>bold</b> & more]]> and ]]&gt; after</field>
			          <field name="entities" type="string">&lt;&amp;&gt;&quot;&apos; &#x263A; &#9731;</field>
			          <field name="world" type="string">Zürich – 東京 – 😀 – &#x1F600;</field>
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

	/** 2 rules have 1 status code, and the last rule has characters that XML and JSON escape. */
	private static final String REFUSAL_RULES = """
			<invoker formatVersion="1">
			  <name>Refusal Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			  </config>
			  <tooManyRequests>
			    <response status="403" contains="rateLimitExceeded"/>
			    <response status="503"/>
			    <response status="200" contains="THROTTLED"/>
			    <response status="403" contains="&quot;quota&quot; &lt; 1 &amp; closed"/>
			  </tooManyRequests>
			  <operations test="getStatus">
			    <operation id="getStatus" name="Get the status">
			      <request method="GET" url="{url}/status"/>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	private static final String REFUSAL_RULES_JSON_FORM = """
			{
			  "formatVersion": 1,
			  "name": "Refusal Desk",
			  "config": [ { "name": "url", "access": "public", "required": true } ],
			  "tooManyRequests": [
			    { "status": "403", "contains": "rateLimitExceeded" },
			    { "status": "503" },
			    { "status": "200", "contains": "THROTTLED" },
			    { "status": "403", "contains": "\\"quota\\" < 1 & closed" }
			  ],
			  "test": "getStatus",
			  "operations": [
			    {
			      "id": "getStatus",
			      "name": "Get the status",
			      "request": { "method": "GET", "url": "{url}/status" },
			      "responses": [ { "status": "200" } ]
			    }
			  ]
			}
			""";

	private InvokerFiles() {
	}

	/**
	 * The valid files for the rules of equal content: the example files, the file with each part, and a file for each
	 * part of the invoker format that the rules of equal content name and that these files do not have. The rules name
	 * indexed fields and items, the attributes and the namespaces of an XML body, a GraphQL body, the characters
	 * <code>\{</code> and <code>\:</code>, the config items with each access, {@code encode} and lifetime, the
	 * authentication steps, the pagination with each target, and default values with spaces, new lines, CDATA
	 * sections, entity references and characters outside ASCII. The indexed fields, the items, the XML body with
	 * attributes and a namespace, the GraphQL body, the config items with each access, {@code encode} and a lifetime
	 * of a whole number, and the authentication steps are in the file with each part. Each file has its own invoker
	 * name, so that 1 owner can upload them all without a number.
	 *
	 * @return each file by a description of it, in a fixed order
	 */
	public static Map<String, String> equalContentFiles() {
		Map<String, String> files = new LinkedHashMap<>();
		files.put("the example file", example());
		files.put("the file with each part", eachPart(""));
		files.put("the example file of the authentication", authenticationExample());
		files.put("the example file of the paging", paginationExample());
		files.put("the escaped characters", escapedCharacters());
		files.put("a lifetime as a step reference", stepReferenceLifetime());
		files.put("a pagination of each target", paginationTargets());
		files.put("the default values", defaultValues());
		return Collections.unmodifiableMap(files);
	}

	/**
	 * A valid file with <code>\{</code> and <code>\:</code> in the text of an item, in a URL, in a default value and in
	 * the value of a header.
	 */
	public static String escapedCharacters() {
		return ESCAPED_CHARACTERS;
	}

	/**
	 * The example file of the authentication with the invoker name {@code Step Lifetime Desk}, whose step item has a
	 * step reference to its own step as its lifetime.
	 */
	public static String stepReferenceLifetime() {
		return AUTHENTICATION_EXAMPLE.replace("<name>Example Token Desk</name>", "<name>Step Lifetime Desk</name>")
			.replace("lifetime=\"3600\"", "lifetime=\"{#method-B.body.$.expires_in}\"");
	}

	/** A valid file with a pagination of each paging kind and of each target. */
	public static String paginationTargets() {
		return PAGINATION_TARGETS;
	}

	/**
	 * A valid file with default values and attribute values with spaces, new lines, CDATA sections, entity references,
	 * character references and characters outside ASCII. The file is UTF-8 and not ASCII.
	 */
	public static String defaultValues() {
		return DEFAULT_VALUES;
	}

	/**
	 * The invoker file of the connector tests, with the invoker name {@code Connector Desk}: the public items
	 * {@code url} (required, default {@code https://desk.example.com}), {@code label} (default
	 * <code>Desk \{eu\:1}</code>, with 2 escapes), {@code team} (no default) and {@code api.version} (default
	 * {@code v2}), the protected items {@code apiKey} (required) and {@code $secret}, and the private item
	 * {@code authorization}. 2 item names have a {@code .} or a {@code $}.
	 */
	public static String connectorExample() {
		return CONNECTOR_EXAMPLE;
	}

	/**
	 * The invoker file of the connector test, with the invoker name {@code Status Desk}: the public item {@code url},
	 * required, the protected item {@code apiKey}, required, and the operation {@code getStatus}, a {@code GET} request
	 * with the URL and the header <code>X-Api-Key: {apiKey}</code>.
	 *
	 * @param url           the URL of {@code getStatus}, for example <code>{url}/status</code>
	 * @param testOperation {@code true} when {@code getStatus} is the test operation; {@code false} for an invoker
	 *                      without a test operation
	 * @param moreItems     more elements {@code item} of the config after {@code apiKey}, each on a new line, or an
	 *                      empty text
	 */
	public static String statusDesk(String url, boolean testOperation, String moreItems) {
		return STATUS_DESK.formatted(url, testOperation ? " test=\"getStatus\"" : "", moreItems);
	}

	/**
	 * The invoker file of the connector test with computed items, with the invoker name {@code Basic Desk}: the public
	 * items {@code url} and {@code username}, required, the protected item {@code password}, required, the public item
	 * {@code realm}, the computed item {@code basicAuth} with the text <code>{username}:{password}</code> and
	 * {@code encode="base64"}, and the computed item {@code account} with the text <code>{username}@{realm}</code>.
	 * The test operation {@code getStatus} is <code>GET {url}/status</code> with the headers
	 * <code>Authorization: Basic {basicAuth}</code> and <code>X-Account: {account}</code>.
	 */
	public static String basicDesk() {
		return BASIC_DESK;
	}

	/**
	 * The invoker file of the connector test with authentication steps, with the invoker name {@code Token Desk}: the
	 * public item {@code url}, required, the protected item {@code clientSecret}, required, and the step items
	 * {@code accessToken} (<code>{#login.body.$.access_token}</code>) and {@code adminToken}
	 * (<code>{#adminLogin.body.$.access_token}</code>). The step {@code login} is a {@code POST} request with the URL
	 * and the header <code>X-Client-Secret: {clientSecret}</code>, and its response 200 is an error when the body has
	 * the field {@code error}. The step {@code adminLogin} is <code>POST {url}/admin/token</code> with the same header. The
	 * test operation {@code getStatus} is <code>GET {url}/status</code> with the header
	 * <code>Authorization: Bearer {accessToken}</code>, so it needs the step {@code login} only. The operation
	 * {@code deleteTickets} is <code>DELETE {url}/tickets</code> with the header
	 * <code>Authorization: Bearer {adminToken}</code>.
	 *
	 * @param loginUrl the URL of the step {@code login}, for example <code>{url}/oauth/token</code>
	 */
	public static String tokenDesk(String loginUrl) {
		return TOKEN_DESK.formatted(loginUrl);
	}

	/**
	 * The invoker file of the connector test with a chain of authentication steps, with the invoker name
	 * {@code Chain Desk}: the public item {@code url}, required, the protected item {@code clientSecret}, required, the
	 * step items {@code sessionId} (<code>{#login.body.$.session}</code>) and {@code accessToken}
	 * (<code>{#exchange.body.$.access_token}</code>), and the computed item {@code bearer}
	 * (<code>Bearer {accessToken}</code>). The file lists the step {@code exchange} first:
	 * <code>POST {url}/oauth/token</code> with the header <code>X-Session: {sessionId}</code>. The step {@code login}
	 * is <code>POST {url}/oauth/login</code> with the header <code>X-Client-Secret: {clientSecret}</code>. The test
	 * operation {@code getStatus} is <code>GET {url}/status</code> with the header <code>Authorization: {bearer}</code>,
	 * so the step references give the order {@code login}, {@code exchange}.
	 */
	public static String chainDesk() {
		return CHAIN_DESK;
	}

	/**
	 * The invoker file of {@link #tokenDesk(String)} whose step item {@code accessToken} has the attribute
	 * {@code lifetime}. The step item {@code adminToken} has no lifetime.
	 *
	 * @param loginUrl the URL of the step {@code login}, for example <code>{url}/oauth/token</code>
	 * @param lifetime the text of the attribute: a whole number of seconds, for example {@code 3600}, or a step
	 *                 reference to the step {@code login}, for example <code>{#login.body.$.expires_in}</code>
	 */
	public static String tokenDeskWithLifetime(String loginUrl, String lifetime) {
		return withLifetime(tokenDesk(loginUrl), "accessToken", lifetime);
	}

	/**
	 * The invoker file of {@link #chainDesk()} whose step item {@code accessToken} of the step {@code exchange} has the
	 * attribute {@code lifetime}. The step item {@code sessionId} of the step {@code login} has no lifetime, and the
	 * computed item {@code bearer} names {@code accessToken}.
	 *
	 * @param lifetime the text of the attribute: a whole number of seconds, for example {@code 3600}
	 */
	public static String chainDeskWithLifetime(String lifetime) {
		return withLifetime(CHAIN_DESK, "accessToken", lifetime);
	}

	/**
	 * The invoker file of {@link #chainDesk()} whose step item {@code sessionId} of the step {@code login} and step item
	 * {@code accessToken} of the step {@code exchange} each have the attribute {@code lifetime}. The computed item
	 * {@code bearer} names {@code accessToken}.
	 *
	 * @param sessionIdLifetime   the lifetime of {@code sessionId}: a whole number of seconds, for example {@code 3600}
	 * @param accessTokenLifetime the lifetime of {@code accessToken}: a whole number of seconds, for example {@code 60}
	 */
	public static String chainDeskWithLifetimes(String sessionIdLifetime, String accessTokenLifetime) {
		return withLifetime(withLifetime(CHAIN_DESK, "sessionId", sessionIdLifetime), "accessToken",
				accessTokenLifetime);
	}

	/** The file with the attribute {@code lifetime} on the private item, which the file has 1 time without one. */
	private static String withLifetime(String file, String item, String lifetime) {
		String startTag = "<item name=\"" + item + "\" access=\"private\">";
		int first = file.indexOf(startTag);
		if (first < 0 || first != file.lastIndexOf(startTag)) {
			throw new IllegalArgumentException("The file must have the private item " + item + " 1 time.");
		}
		return file.replace(startTag,
				"<item name=\"" + item + "\" access=\"private\" lifetime=\"" + lifetime + "\">");
	}

	/**
	 * The invoker file of the connector test with a sequence of computed items, with the invoker name
	 * {@code Sequence Desk}: the public items {@code url} and {@code username}, required, the protected item
	 * {@code password}, required, and the computed items {@code link1} to {@code link<count>}. Each computed item names
	 * the next one, and the last one has the text <code>{username}:{password}</code>. The test operation
	 * {@code getStatus} is <code>GET {url}/status</code> with the header <code>Authorization: Basic {link1}</code>.
	 *
	 * @param count the number of computed items, 1 or more
	 */
	public static String computedItemSequence(int count) {
		StringBuilder items = new StringBuilder();
		for (int i = 1; i <= count; i++) {
			String text = i < count ? "{link" + (i + 1) + "}" : "{username}:{password}";
			items.append("\n    <item name=\"link").append(i).append("\" access=\"private\">").append(text)
				.append("</item>");
		}
		return SEQUENCE_DESK.formatted(items);
	}

	/** A complete invoker file with 2 operations, safe and well-formed: the example file. */
	public static String example() {
		return EXAMPLE;
	}

	public static String refusalRules() {
		return REFUSAL_RULES;
	}

	public static String refusalRulesJsonForm() {
		return REFUSAL_RULES_JSON_FORM;
	}

	/** Each rule has a line of its own. */
	public static String withRefusalRules(String file, String... rules) {
		String element = Arrays.stream(rules)
			.collect(Collectors.joining("\n    ", "  <tooManyRequests>\n    ", "\n  </tooManyRequests>\n"));
		return file.replace("  <operations", element + "  <operations");
	}

	/** The JSON form of {@link #example()}, with the sample body of each request and each response with a body. */
	public static String exampleJsonForm() {
		return EXAMPLE_JSON_FORM;
	}

	/**
	 * The example file of the authentication, safe and well-formed: 2 authentication steps without a name, 3 private
	 * items with a text, a step item with the lifetime 3600, and 1 operation.
	 */
	public static String authenticationExample() {
		return AUTHENTICATION_EXAMPLE;
	}

	/** The JSON form of {@link #authenticationExample()}, with the sample body of each request with a body. */
	public static String authenticationExampleJsonForm() {
		return AUTHENTICATION_EXAMPLE_JSON_FORM;
	}

	/**
	 * The example file of the paging, safe and well-formed: the operation {@code searchIssues} with a pagination of
	 * the paging kind {@code offset} and its target, and the operation {@code listProjects} without a pagination.
	 */
	public static String paginationExample() {
		return PAGINATION_EXAMPLE;
	}

	/** The JSON form of {@link #paginationExample()}, with the pagination of {@code searchIssues} as an object. */
	public static String paginationExampleJsonForm() {
		return PAGINATION_EXAMPLE_JSON_FORM;
	}

	/**
	 * A valid file with each element and each attribute of the format at least once, except the pagination.
	 *
	 * @param text the text at the end of each part that can hold a free text, for example a {@link #marker()}; empty
	 *             for the plain file. Letters and digits only, so each name and each ID stays valid.
	 */
	public static String eachPart(String text) {
		return EACH_PART.formatted(text);
	}

	/**
	 * The JSON form of {@link #eachPart(String)} with the same text, with the sample body of each request and each
	 * response with a body of the kind JSON, XML, form or multipart.
	 *
	 * @param text the text at the end of each part that can hold a free text
	 */
	public static String eachPartJsonForm(String text) {
		return EACH_PART_JSON_FORM.formatted(text);
	}

	/**
	 * The file of {@link #example()} with spaces before the end tag of its root element, so that the file has exactly
	 * the number of bytes. The file stays safe and well-formed, and a reader that keeps only the first part of the
	 * bytes loses the end tag of the root element.
	 *
	 * @param bytes the size of the file, at least the size of the example
	 */
	public static byte[] exampleOfSize(int bytes) {
		return ofSize(EXAMPLE, bytes);
	}

	/**
	 * The file with spaces before the end tag of its root element, so that it has exactly the number of bytes in
	 * UTF-8. A well-formed file stays well-formed, and each text of the file stays in the first part of the bytes.
	 *
	 * @param file  an invoker file with the end tag of the root element {@code invoker}
	 * @param bytes the size of the file, at least the size of the given file
	 */
	public static byte[] ofSize(String file, int bytes) {
		int rootEnd = file.lastIndexOf(ROOT_END_TAG);
		byte[] head = file.substring(0, rootEnd).getBytes(StandardCharsets.UTF_8);
		byte[] tail = file.substring(rootEnd).getBytes(StandardCharsets.UTF_8);
		if (bytes < head.length + tail.length) {
			throw new IllegalArgumentException("The file has more than " + bytes + " bytes.");
		}
		byte[] sized = new byte[bytes];
		System.arraycopy(head, 0, sized, 0, head.length);
		Arrays.fill(sized, head.length, bytes - tail.length, (byte) ' ');
		System.arraycopy(tail, 0, sized, bytes - tail.length, tail.length);
		return sized;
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
