package io.opencelium.core.workflow.access;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.share.AccessView;
import io.opencelium.core.share.ShareResult;
import io.opencelium.core.share.ShareService;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.store.WorkflowService;

/**
 * The endpoints of the access of a workflow: the read of the owner and the ACL entries, and the change of 1 ACL entry.
 * Each makes 1 call of the share service, which holds the rules, with the service of the workflows as the shared
 * resource, and changes the result into a response. A session JWT is sufficient, and the access level {@code admin} on
 * the workflow is necessary.
 * <p>
 * The 2 endpoints have the same response, with the field {@code owner} with the username of the owner, and the field
 * {@code entries} with 1 item for each ACL entry. The response shows no user ID, and no name and no node of the workflow.
 * A key that no workflow has, and the key of a workflow that the OpenCelium user has no access to, give the same
 * response, the error {@code workflow-not-found}. The methods catch no exception: an access level that is too low leaves
 * them as the refusal of the access control, and the access-denied handler of the security chain answers it with the
 * status code 403.
 * <p>
 * The change takes no header {@code If-Match}, because an ACL entry is no content of the workflow. The method hands on
 * the stream of the body, whatever its media type is, and the service reads it only after it examined the access, so a
 * body error does not show to an OpenCelium user without access.
 */
@RestController
@Tag(name = "Workflow access", description = "The ACL of a workflow: the access levels of other OpenCelium users on it."
		+ " The access levels are view, execute, edit, delete and admin, each with the rights of the levels before it."
		+ " The owner always has admin. An access level on a workflow gives none on its connectors and its global"
		+ " variables, but the read of the workflow shows each value of each node. Both endpoints need the access level"
		+ " admin.")
class WorkflowAccessController {

	private static final String ACCESS_PATH = ApiPath.PREFIX + "/workflows/{key}/access";

	private static final String STORED_SENDER = " Core reads the sender from the database: a sender that the database"
			+ " does not hold any more, for example because the OpenCelium user was deleted after its login, gets the"
			+ " answer to a request without a valid token, the status code 401. An admin that is locked, or that has no"
			+ " role ADMIN in the database, has only the access level of the owner and the ACL entries.";

	private final ShareService shares;

	private final WorkflowService workflows;

	WorkflowAccessController(ShareService shares, WorkflowService workflows) {
		this.shares = shares;
		this.workflows = workflows;
	}

	@GetMapping(ACCESS_PATH)
	@Operation(summary = "Read the access of a workflow",
			description = "Gives the owner and the ACL entries of the workflow. An entry names only a username."
					+ STORED_SENDER)
	@ApiResponse(responseCode = "200", description = "The owner and the ACL entries of the workflow.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = AccessResponse.class)))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " admin on the workflow.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium"
			+ " user has no access level on it.")
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key) {
		return shares.read(workflows, principal, key)
			.<ResponseEntity<?>>map(view -> ResponseEntity.ok(AccessResponse.of(view)))
			.orElseGet(WorkflowError.NOT_FOUND::response);
	}

	@PutMapping(ACCESS_PATH)
	@Operation(summary = "Change 1 ACL entry of a workflow",
			description = "Sets the access level of 1 OpenCelium user, or of each OpenCelium user of the tenant, on the"
					+ " workflow. The level none removes the entry. The change keeps the revision number, so the request"
					+ " has no header If-Match. Core reads the body whatever its media type is, and only after it"
					+ " examined the access." + STORED_SENDER,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The ACL entry: only the field user or only the field everyone, and the field level.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = AccessForm.class))))
	@ApiResponse(responseCode = "200", description = "The owner and the ACL entries of the workflow after the change.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = AccessResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-access-request: the body has another form, the user is"
			+ " empty, the level is not view, execute, edit, delete, admin or none, or everyone has the level admin."
			+ " unknown-user: no OpenCelium user of the tenant has the text as its username or its email."
			+ " ambiguous-user: the text is the username of 1 OpenCelium user and the email of another."
			+ " owner-access-entry: the entry names the owner, who always has admin.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " admin on the workflow.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium"
			+ " user has no access level on it.")
	ResponseEntity<?> share(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (shares.share(workflows, principal, key, body)) {
			case ShareResult.Shared shared -> ResponseEntity.ok(AccessResponse.of(shared.view()));
			case ShareResult.Refused refused -> refused.error().response();
			case ShareResult.NotFound _ -> WorkflowError.NOT_FOUND.response();
		};
	}

	/**
	 * The body of the response. Each field is in the body, also {@code owner} when it is {@code null}.
	 *
	 * @param owner   the username of the owner
	 * @param entries the ACL entries
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "WorkflowAccess", description = "The access of a workflow.")
	record AccessResponse(@Schema(description = "The username of the owner, or null when the owner does not exist any"
			+ " more.") String owner,
			@Schema(description = "The ACL entries.") List<EntryResponse> entries) {

		static AccessResponse of(AccessView view) {
			return new AccessResponse(view.owner(), view.entries().stream().map(EntryResponse::of).toList());
		}

		/** Without the username: Spring writes the body of a response to the log. */
		@Override
		public String toString() {
			return "AccessResponse[entries=" + entries.size() + "]";
		}

	}

	/**
	 * An ACL entry in the JSON form: {@code user} is only in the item of an entry for 1 OpenCelium user, and
	 * {@code everyone} is only in the item of an entry for each OpenCelium user of the tenant.
	 *
	 * @param user     the username of the OpenCelium user
	 * @param everyone {@code true} for an entry for each OpenCelium user of the tenant
	 * @param level    the access level in lower case
	 */
	@Schema(name = "WorkflowAccessEntry", description = "An ACL entry: only the field user or only the field everyone,"
			+ " and the field level.")
	record EntryResponse(
			@Schema(description = "Only in an entry for 1 OpenCelium user: the username.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String user,
			@Schema(description = "Only in an entry for each OpenCelium user of the tenant: true.")
			@JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean everyone,
			@Schema(description = "The access level in lower case: view, execute, edit, delete or admin.") String level) {

		static EntryResponse of(AccessView.Entry entry) {
			return new EntryResponse(entry.user(), entry.everyone(), entry.level().name().toLowerCase(Locale.ROOT));
		}

		/** Without the username: Spring writes the body of a response to the log. */
		@Override
		public String toString() {
			return "EntryResponse[everyone=" + everyone + ", level=" + level + "]";
		}

	}

	/**
	 * The form of the body of a change of 1 ACL entry in the OpenAPI document; the share service reads the body.
	 *
	 * @param user     the username or the email of 1 OpenCelium user
	 * @param everyone {@code true} for each OpenCelium user of the tenant
	 * @param level    the access level
	 */
	@Schema(name = "WorkflowAccessChange", description = "The change of 1 ACL entry.")
	record AccessForm(
			@Schema(description = "The username or the email of 1 OpenCelium user of the tenant.") String user,
			@Schema(description = "True for each OpenCelium user of the tenant. The level is then delete or lower.",
					allowableValues = "true") Boolean everyone,
			@Schema(description = "The access level. The level none removes the entry.",
					allowableValues = { "view", "execute", "edit", "delete", "admin", "none" },
					requiredMode = Schema.RequiredMode.REQUIRED) String level) {

	}

}
