package io.opencelium.core.workflow.store;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.MemberOnly;
import io.opencelium.core.authz.TenantAdminOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.ScriptsBusyException;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowForm;
import io.opencelium.core.workflow.shared.WorkflowResponse;

/**
 * The endpoints of the make, the read, the delete and the list of the workflows. Each makes 1 call of
 * {@link WorkflowService}, which holds the rules, and changes the result into a response. The make needs the permission
 * rule "member", and it refuses a sender that was deleted after its login as a request without a valid token. The list
 * of each workflow of the tenant needs the permission rule "tenant admin". For each other endpoint, a session JWT is
 * sufficient. The read needs the access level {@code view} on the workflow, and the delete needs {@code delete}.
 * <p>
 * An unexpected error of the make or of the read gets the error {@code make-failed} or {@code read-failed}. The log line
 * and the response name no value of the workflow, because the text of an exception can hold one, for example the text of
 * a stored workflow that Spring Data cannot read: the log line holds only the class of the exception. A connection that
 * fails during the read of the body is no error of the make, so the servlet container handles it. The delete and the
 * lists need no such error, because they read no part of a draft. The read has no refused access level: {@code view} is the
 * lowest one, and without an access level the workflow does not exist for the OpenCelium user.
 */
@RestController
@Tag(name = "Workflows", description = "The workflows of an OpenCelium user: the settings, the nodes, their order and the"
		+ " layout.")
class WorkflowController {

	private static final String PATH = ApiPath.PREFIX + "/workflows";

	/** The query parameter of the list of each workflow of the tenant, with its only value. */
	private static final String ALL_WORKFLOWS = "all=true";

	private static final Log log = LogFactory.getLog(WorkflowController.class);

	private final WorkflowService workflows;

	WorkflowController(WorkflowService workflows) {
		this.workflows = workflows;
	}

	/**
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, which {@link BodyReader} reads up to its size limit
	 * @throws IOException when the connection to the HTTP client fails during the read of the body
	 */
	@MemberOnly
	@InUserLine
	@PostMapping(PATH)
	@Operation(summary = "Make a workflow",
			description = "Makes a workflow with a name and a draft. The OpenCelium user is its owner. A new workflow has no"
					+ " ACL entry, so only the owner and the tenant admin have access to it. The response is the read form"
					+ " of the new workflow, with the revision number 1 in the header ETag and the access level admin in"
					+ " the field access. The OpenCelium user needs the access level execute on the connector of each node"
					+ " and on each global variable that a node names. A new workflow cannot name a global variable with a"
					+ " workflow limit, because the limit cannot have its workflow key yet. A placeholder in an expression"
					+ " names a public item of the connector of its node. Core keeps the nodes and their order as the body"
					+ " gives them, and it compares nothing else of a node with an invoker. The settings are optional, and"
					+ " core adds no default value to them. A setting above an admin limit is an error. A syntax error in"
					+ " the code of a script is an error too, and core does not run the code. In an installation without a"
					+ " script service, as in the cloud mode, each script is an error. The field"
					+ " appliedSettings of the response gives the settings that the next run uses. A workflow with an error"
					+ " keeps nothing. A sender that was deleted after its login gets the answer to a request without a"
					+ " valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The workflow, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = WorkflowForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new workflow. The header ETag is its revision"
			+ " number \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-workflow: the workflow has an error. The fields errors and"
			+ " warnings name each error and each warning, the same as the check of the workflow. invalid-workflow-body:"
			+ " the body is not exactly 1 JSON object, or an object in it has the same key 2 times, or it is above a limit"
			+ " of the JSON reader: 500 levels, a key of 50,000 characters, a number of 1,000 characters.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "409", description = "workflow-name-in-use: the OpenCelium user has a workflow with the"
			+ " workflow name. The comparison is not case-sensitive.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes, or the workflow is too large for the database. The database needs more bytes than the JSON text for"
			+ " some values, for example for a long list of small numbers.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "make-failed: the make ended with an unexpected error. Core can"
			+ " have kept the workflow, or not.")
	@ApiResponse(responseCode = "503", description = "scripts-busy: core examines the code of only a few scripts at the"
			+ " same time. The scripts of the body waited longer than 5 seconds together. Core keeps nothing. Try again"
			+ " later. " + WorkflowError.BUSY_TEXT)
	ResponseEntity<?> make(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		try {
			return switch (BodyReader.readRequest(contentType, contentLength, body)) {
				case BodyResult.Refused refused -> refused.error().response();
				case BodyResult.Read read -> responseOf(workflows.make(principal, read.body()));
			};
		}
		catch (ScriptsBusyException _) {
			return WorkflowError.SCRIPTS_BUSY.response();
		}
		catch (RuntimeException failure) {
			log.error("The make of a workflow failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return WorkflowError.MAKE_FAILED.response();
		}
	}

	@InUserLine
	@GetMapping(PATH + "/{key}")
	@Operation(summary = "Read a workflow",
			description = "Gives the read form of the workflow to each OpenCelium user with the access level view or higher"
					+ " on it: as the owner, through an ACL entry, or through the permission rule tenant admin. The field"
					+ " access gives this access level. The draft has the nodes, the order and the layout with each key and"
					+ " each value of the save, the same for each access level. The field settings gives only the choices of"
					+ " the save, also the same for each access level. The field appliedSettings gives the settings that"
					+ " the next run uses: each choice, admin limit or default at the time of the read. The field warnings"
					+ " gives the warnings of the workflow at the time of the read, also a warning for each node with a"
					+ " connector or a global variable on which the OpenCelium user does not have the access level execute,"
					+ " or with a global variable whose workflow limit does not have the workflow, and for each expression"
					+ " with a placeholder that names no public item of the connector any more. A setting above an admin"
					+ " limit also gives a warning, because an installation admin can lower the limit. The header ETag is the"
					+ " revision number of the workflow, for example \"1\".")
	@ApiResponse(responseCode = "200", description = "The read form of the workflow. The header ETag is its revision"
			+ " number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowResponse.class)))
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it.")
	@ApiResponse(responseCode = "500", description = "read-failed: the read ended with an unexpected error.")
	@ApiResponse(responseCode = "503", description = WorkflowError.BUSY_TEXT)
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key) {
		try {
			return workflows.read(principal, key)
				.<ResponseEntity<?>>map(found -> WorkflowResponse.of(HttpStatus.OK, found))
				.orElseGet(WorkflowError.NOT_FOUND::response);
		}
		catch (RuntimeException failure) {
			log.error("The read of a workflow failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return WorkflowError.READ_FAILED.response();
		}
	}

	/** The security filter chain answers a refused access level. */
	@DeleteMapping(PATH + "/{key}")
	@Operation(summary = "Delete a workflow",
			description = "Deletes 1 workflow. The OpenCelium user needs the access level delete on the workflow. The"
					+ " request has no header If-Match. The owner can use the workflow name again after the delete.")
	@ApiResponse(responseCode = "204", description = "The workflow is deleted.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on the workflow.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it.")
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key) {
		return workflows.delete(principal, key) ? ResponseEntity.noContent().build()
				: WorkflowError.NOT_FOUND.response();
	}

	@InUserLine
	@GetMapping(PATH)
	@Operation(summary = "List the workflows",
			description = "A JSON array without pages, in the order of the workflow names, not case-sensitive: 1 entry for"
					+ " each workflow that the OpenCelium user owns, and for each workflow with an ACL entry for the user or"
					+ " for each OpenCelium user. The tenant admin gets only the workflows that it owns or that are shared"
					+ " with it, and the query parameter all=true gives it each workflow of the tenant. Workflows with names"
					+ " that differ only in upper case and lower case are in the order of the usernames of their owners. An"
					+ " entry has the access level of the OpenCelium user in the field access, no settings and no part of"
					+ " the draft.")
	@Parameter(name = "all", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = "true"),
			description = "With the value true: the list of each workflow of the tenant, in the same form. Only for the"
					+ " permission rule tenant admin, and another OpenCelium user gets 403 with the error access-denied."
					+ " The field access of each entry is then the access level of the tenant admin.")
	@ApiResponse(responseCode = "200", description = "The workflows; an empty array when the OpenCelium user has none.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					array = @ArraySchema(schema = @Schema(implementation = ListItem.class))))
	@ApiResponse(responseCode = "403", description = "access-denied: the query parameter all=true, and the OpenCelium"
			+ " user does not pass the permission rule tenant admin.")
	@ApiResponse(responseCode = "503", description = WorkflowError.BUSY_TEXT)
	List<ListItem> list(@AuthenticationPrincipal UserPrincipal principal) {
		return workflows.list(principal).stream().map(ListItem::of).toList();
	}

	/**
	 * The list of each workflow of the current tenant, in the form of {@link #list}, for the tenant admin only: the
	 * method security refuses another OpenCelium user with the status code 403. Only the query parameter {@code all}
	 * with the value {@code true} selects this list.
	 */
	@TenantAdminOnly
	@InUserLine
	@GetMapping(path = PATH, params = ALL_WORKFLOWS)
	@Hidden
	List<ListItem> listAll(@AuthenticationPrincipal UserPrincipal principal) {
		return workflows.listAll(principal).stream().map(ListItem::of).toList();
	}

	private static ResponseEntity<?> responseOf(MakeResult result) {
		return switch (result) {
			case MakeResult.Made made -> WorkflowResponse.of(HttpStatus.CREATED, made.workflow());
			case MakeResult.Invalid invalid ->
				WorkflowError.INVALID_WORKFLOW.responseWith(invalid.check().toResponse());
			case MakeResult.TooLarge _ -> WorkflowError.BODY_TOO_LARGE.response();
			case MakeResult.NameInUse _ -> WorkflowError.NAME_IN_USE.response();
		};
	}

	/**
	 * The JSON form of an entry of the list. Each field is in the entry, also a field with {@code null}.
	 *
	 * @param key         the workflow key
	 * @param name        the workflow name
	 * @param description the description, or {@code null}
	 * @param owner       the username of the owner, or {@code null} when the owner does not exist any more
	 * @param access      the access level of the OpenCelium user who lists, in lower case
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "WorkflowListItem", description = "A workflow of the list. Each field is in the entry, also a field"
			+ " with null. The entry has no settings and no part of the draft.")
	record ListItem(@Schema(description = "The workflow key.") String key,
			@Schema(description = "The workflow name.") String name,
			@Schema(description = "The description, or null.") String description,
			@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
			String owner,
			@Schema(description = "The access level of the OpenCelium user who lists: view, execute, edit, delete or"
					+ " admin.") String access) {

		static ListItem of(WorkflowListItem item) {
			return new ListItem(item.key(), item.name(), item.description(), item.owner(),
					item.access().name().toLowerCase(Locale.ROOT));
		}

		/** Without the name, the description and the owner: Spring writes the body of a response to the log. */
		@Override
		public String toString() {
			return "ListItem[key=" + key + ", access=" + access + "]";
		}

	}

}
