package io.opencelium.core.workflow.shared;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The JSON form of the read form of 1 workflow, as the body of a response. Each field is in the body, also a field with
 * {@code null}. The revision number is not in the body: the header {@code ETag} gives it.
 *
 * @param key             the workflow key
 * @param name            the workflow name
 * @param description     the description, or {@code null}
 * @param owner           the username of the owner, or {@code null} when the owner does not exist any more
 * @param access          the access level of the OpenCelium user who sends the request, in lower case
 * @param settings        the settings, with only the choices of the save; empty without a choice
 * @param appliedSettings the settings that the next run of the workflow uses
 * @param draft           the nodes, their order and the layout
 * @param warnings        the warnings of the workflow
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "Workflow", description = "The read form of a workflow. Each field is in the body, also a field with"
		+ " null.")
public record WorkflowResponse(@Schema(description = "The workflow key.") String key,
		@Schema(description = "The workflow name.") String name,
		@Schema(description = "The description, or null.") String description,
		@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
		String owner,
		@Schema(description = "The access level of the OpenCelium user on the workflow: view, execute, edit, delete or"
				+ " admin.") String access,
		@Schema(description = "The settings of the workflow, with only the choices of the save. Core adds no default value,"
				+ " so a workflow without a choice has an empty object. A fullLog without a choice is not in it.",
				implementation = WorkflowForm.SettingsForm.class) Map<String, Object> settings,
		@Schema(description = "The settings that the next run of the workflow uses, when it is not a test run. A make and a"
				+ " change ignore this field, so a default in it does not become a choice.")
		AppliedSettingsForm appliedSettings,
		@Schema(description = "The nodes, their order and the layout, as the save gave them. Core adds no default value.",
				implementation = WorkflowForm.DraftForm.class) Map<String, Object> draft,
		@Schema(description = "The warnings of the workflow, 100 or less; empty for a workflow without a warning.")
		List<CheckResponse.Entry> warnings) {

	/**
	 * @param status   the status code of the response
	 * @param workflow the read form of the workflow
	 * @return the response with the read form as its body and the revision number as a strong entity tag in the header
	 *         {@code ETag}
	 */
	public static ResponseEntity<WorkflowResponse> of(HttpStatus status, WorkflowView workflow) {
		// Spring keeps a value that starts and ends with a quote as it is, so the header gets exactly this text.
		return ResponseEntity.status(status)
			.eTag("\"" + workflow.revision() + "\"")
			.body(new WorkflowResponse(workflow.key(), workflow.name(), workflow.description(), workflow.owner(),
					workflow.access().name().toLowerCase(Locale.ROOT), workflow.settings().toFields(),
					AppliedSettingsForm.of(workflow.appliedSettings()), workflow.draft(), workflow.warnings()));
	}

	/**
	 * Without the name, the description, the owner, the 2 forms of the settings and the draft: Spring writes the body of a
	 * response to the log.
	 */
	@Override
	public String toString() {
		return "WorkflowResponse[key=" + key + ", access=" + access + "]";
	}

}
