package io.opencelium.core.workflow.template;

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
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.share.AccessView;
import io.opencelium.core.share.ShareResult;
import io.opencelium.core.share.ShareService;
import io.opencelium.core.workflow.shared.WorkflowError;

@RestController
@Tag(name = "Workflow template access", description = "The ACL of a workflow template: the access levels of other"
		+ " OpenCelium users on it. The access levels are view, edit, delete and admin, each with the rights of the"
		+ " levels before it. The owner always has admin. An access level on a workflow template gives none on a"
		+ " connector, an invoker or a global variable, but the read of the workflow template shows each value of each"
		+ " node. Both endpoints need the access level admin.")
class WorkflowTemplateAccessController {

	private static final String ACCESS_PATH = ApiPath.PREFIX + "/workflow-templates/{key}/access";

	private static final String STORED_SENDER = " Core reads the sender from the database: a sender that the database"
			+ " does not hold any more, for example because the OpenCelium user was deleted after its login, gets the"
			+ " answer to a request without a valid token, the status code 401. An admin that has no"
			+ " role ADMIN in the database has only the access level of the owner and the ACL entries.";

	private final ShareService shares;

	private final WorkflowTemplateService templates;

	WorkflowTemplateAccessController(ShareService shares, WorkflowTemplateService templates) {
		this.shares = shares;
		this.templates = templates;
	}

	@GetMapping(ACCESS_PATH)
	@Operation(summary = "Read the access of a workflow template",
			description = "Gives the owner and the ACL entries of the workflow template. An entry names only a username."
					+ STORED_SENDER)
	@ApiResponse(responseCode = "200", description = "The owner and the ACL entries of the workflow template.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = AccessResponse.class)))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " admin on the workflow template.")
	@ApiResponse(responseCode = "404", description = "workflow-template-not-found: no workflow template has the key, or"
			+ " the OpenCelium user has no access level on it.")
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The template key.") @PathVariable String key) {
		return shares.read(templates, principal, key)
			.<ResponseEntity<?>>map(view -> ResponseEntity.ok(AccessResponse.of(view)))
			.orElseGet(WorkflowError.TEMPLATE_NOT_FOUND::response);
	}

	@PutMapping(ACCESS_PATH)
	@Operation(summary = "Change 1 ACL entry of a workflow template",
			description = "Sets the access level of 1 OpenCelium user, or of each OpenCelium user of the tenant, on the"
					+ " workflow template. The level none removes the entry. The change keeps the revision number, so the"
					+ " request has no header If-Match. A typed credential in a node does not stop a share. Core reads the"
					+ " body whatever its media type is, and only after it examined the access." + STORED_SENDER,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The ACL entry: only the field user or only the field everyone, and the field level.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = AccessForm.class))))
	@ApiResponse(responseCode = "200",
			description = "The owner and the ACL entries of the workflow template after the change.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = AccessResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-access-request: the body has another form, the user is"
			+ " empty, the level is not view, edit, delete, admin or none, or everyone has the level admin."
			+ " unknown-user: no OpenCelium user of the tenant has the text as its username or its email."
			+ " ambiguous-user: the text is the username of 1 OpenCelium user and the email of another."
			+ " owner-access-entry: the entry names the owner, who always has admin.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " admin on the workflow template." + ApiDocs.LOCKED_SENDER)
	@ApiResponse(responseCode = "404", description = "workflow-template-not-found: no workflow template has the key, or"
			+ " the OpenCelium user has no access level on it.")
	ResponseEntity<?> share(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The template key.") @PathVariable String key,
			// The stream itself: a message converter would read the body before the check of the access.
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (shares.share(templates, principal, key, body)) {
			case ShareResult.Shared shared -> ResponseEntity.ok(AccessResponse.of(shared.view()));
			case ShareResult.Refused refused -> refused.error().response();
			case ShareResult.NotFound _ -> WorkflowError.TEMPLATE_NOT_FOUND.response();
		};
	}

	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "WorkflowTemplateAccess", description = "The access of a workflow template.")
	record AccessResponse(@Schema(description = "The username of the owner, or null when the owner does not exist any"
			+ " more.") @Nullable String owner,
			@Schema(description = "The ACL entries.") List<EntryResponse> entries) {

		static AccessResponse of(AccessView view) {
			return new AccessResponse(view.owner(), view.entries().stream().map(EntryResponse::of).toList());
		}

		/// Without the usernames: Spring writes the body of a response to the log.
		@Override
		public String toString() {
			return "AccessResponse[entries=" + entries.size() + "]";
		}

	}

	@Schema(name = "WorkflowTemplateAccessEntry", description = "An ACL entry: only the field user or only the field"
			+ " everyone, and the field level.")
	record EntryResponse(
			@Schema(description = "Only in an entry for 1 OpenCelium user: the username.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String user,
			@Schema(description = "Only in an entry for each OpenCelium user of the tenant: true.")
			@JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean everyone,
			@Schema(description = "The access level in lower case: view, edit, delete or admin.") String level) {

		static EntryResponse of(AccessView.Entry entry) {
			return new EntryResponse(entry.user(), entry.everyone(), entry.level().name().toLowerCase(Locale.ROOT));
		}

		/// Without the username: Spring writes the body of a response to the log.
		@Override
		public String toString() {
			return "EntryResponse[everyone=" + everyone + ", level=" + level + "]";
		}

	}

	/// Only for the OpenAPI document: the share service reads the body.
	@Schema(name = "WorkflowTemplateAccessChange", description = "The change of 1 ACL entry.")
	record AccessForm(
			@Schema(description = "The username or the email of 1 OpenCelium user of the tenant.")
			@Nullable String user,
			@Schema(description = "True for each OpenCelium user of the tenant. The level is then delete or lower.",
					allowableValues = "true") @Nullable Boolean everyone,
			@Schema(description = "The access level. The level none removes the entry.",
					allowableValues = { "view", "edit", "delete", "admin", "none" },
					requiredMode = Schema.RequiredMode.REQUIRED) String level) {

	}

}
