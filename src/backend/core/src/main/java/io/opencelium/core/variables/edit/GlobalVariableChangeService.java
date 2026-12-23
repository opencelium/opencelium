package io.opencelium.core.variables.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.variables.shared.BodyReader;
import io.opencelium.core.variables.shared.BodyResult;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.shared.GlobalVariableFields;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.store.GlobalVariableService;
import io.opencelium.core.variables.store.UpdateResult;
import io.opencelium.core.variables.use.GlobalVariableUse;
import io.opencelium.core.variables.use.UsingWorkflows;
import io.opencelium.core.variables.use.WorkflowKeyAccess;

/**
 * The change of a global variable by an OpenCelium user who has the access level {@code edit} on it: the owner, an
 * OpenCelium user with an ACL entry that gives {@code edit} or more, and the tenant admin. The first failure of these
 * steps is the result:
 * <ol>
 * <li>The global variable key and the access level of the sender. A key that no global variable has and a global
 * variable without an access level for the sender give the same result, and an access level below {@code edit} gives the
 * refusal of the access control.</li>
 * <li>The revision number of the request against the stored one: no revision number, a header that is no strong entity
 * tag of a revision number, or another revision number.</li>
 * <li>The media type of the body, its size and its JSON form. The service reads the body only after the first 2 steps,
 * so a body that core refuses never hides that the sender has no access or an old revision number.</li>
 * <li>The fields of the body: 1 field or more, and each with the rules of a make. A new address of a secret and a change
 * of {@code secret} must also give the value.</li>
 * <li>The access of the sender to each new workflow key of the workflow limit. A key that no workflow has and the key of
 * a workflow without access give the same result. A key that the workflow limit has already needs no access, because
 * another OpenCelium user can own that workflow, or its owner has deleted it.</li>
 * <li>The workflows that use the global variable. A new name and a change of {@code secret} break the reference of each of
 * them, and a new workflow limit breaks the reference of each one that is not in it.</li>
 * <li>The conditional write of {@link GlobalVariableService}, which keeps the change only when the sender still has the
 * access level, the stored revision number is still the one of the first step, and no other global variable of the
 * tenant has the name. A client can hold back its body, so the access and the revision number can change before this
 * step. A new secret goes into the secret storage only in this step, and a refused write leaves none behind.</li>
 * </ol>
 * The result and the log hold no value of the body.
 */
@Service
final class GlobalVariableChangeService {

	private final GlobalVariableService variables;

	private final WorkflowKeyAccess workflowAccess;

	private final GlobalVariableUse use;

	GlobalVariableChangeService(GlobalVariableService variables, WorkflowKeyAccess workflowAccess,
			GlobalVariableUse use) {
		this.variables = variables;
		this.workflowAccess = workflowAccess;
		this.use = use;
	}

	/**
	 * @param sender    the OpenCelium user who changes the global variable
	 * @param key       the global variable key
	 * @param ifMatch   the revision number that the request gives
	 * @param mediaType the media type of the body; {@code null} for a request without it
	 * @param body      the body of the request, read only when the first 2 steps pass
	 * @return what the change did
	 * @throws IOException                   when the connection to the HTTP client fails during the read of the body
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender is below {@code edit},
	 *                                       also when it dropped below it after the first step; core keeps nothing
	 */
	ChangeResult change(UserPrincipal sender, String key, IfMatch ifMatch, String mediaType, InputStream body)
			throws IOException {
		Optional<GlobalVariableView> found = variables.readForChange(sender, key);
		if (found.isEmpty()) {
			return new ChangeResult.Refused(GlobalVariableError.NOT_FOUND);
		}
		GlobalVariableView current = found.get();
		Optional<GlobalVariableError> unmet = unmetRevision(ifMatch, current.revision());
		if (unmet.isPresent()) {
			return new ChangeResult.Refused(unmet.get());
		}
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> new ChangeResult.Refused(refused.error());
			case BodyResult.Read read -> examineAndKeep(sender, current, read.body());
		};
	}

	/** @return the error when the header is no revision number or not the stored one; nothing when it is */
	private static Optional<GlobalVariableError> unmetRevision(IfMatch ifMatch, long stored) {
		return switch (ifMatch) {
			case IfMatch.Missing _ -> Optional.of(GlobalVariableError.REVISION_REQUIRED);
			case IfMatch.NoRevision _ -> Optional.of(GlobalVariableError.REVISION_MISMATCH);
			case IfMatch.Revision given -> given.number() == stored ? Optional.empty()
					: Optional.of(GlobalVariableError.REVISION_MISMATCH);
		};
	}

	/** An empty body has no field that an error can name, so it is an incorrect body and not an incorrect field. */
	private ChangeResult examineAndKeep(UserPrincipal sender, GlobalVariableView current, GlobalVariableBody body) {
		if (body.fields().isEmpty()) {
			return new ChangeResult.Refused(GlobalVariableError.INVALID_BODY);
		}
		return switch (new ChangeBody(body).examine(current)) {
			case ChangeBody.Examined.Refused refused -> new ChangeResult.Invalid(refused.errors());
			case ChangeBody.Examined.Accepted accepted -> examineWorkflowsAndKeep(sender, current, accepted);
		};
	}

	private ChangeResult examineWorkflowsAndKeep(UserPrincipal sender, GlobalVariableView current,
			ChangeBody.Examined.Accepted accepted) {
		if (!workflowAccess.keysWithoutAccess(sender, newWorkflowKeys(current, accepted)).isEmpty()) {
			return new ChangeResult.Refused(GlobalVariableError.WORKFLOW_NOT_FOUND);
		}
		UsingWorkflows broken = brokenWorkflows(sender, current, accepted);
		if (!broken.isEmpty()) {
			return new ChangeResult.InUse(broken);
		}
		return keep(sender, current, accepted);
	}

	/** @return the workflow keys that the change adds to the workflow limit; empty when it adds none */
	private static Set<String> newWorkflowKeys(GlobalVariableView current, ChangeBody.Examined.Accepted accepted) {
		Set<String> keys = keysOf(accepted.workflows());
		keys.removeAll(keysOf(current.workflows()));
		return keys;
	}

	/**
	 * Asks for the use only when the change can break a reference, so that no other change needs the query. A workflow
	 * limit with the same keys as the stored one is not new, also in another order.
	 *
	 * @return the workflows whose reference the change makes incorrect
	 */
	private UsingWorkflows brokenWorkflows(UserPrincipal sender, GlobalVariableView current,
			ChangeBody.Examined.Accepted accepted) {
		if (!accepted.name().equals(current.name()) || accepted.secret() != current.secret()) {
			return use.workflowsUsing(sender, current.name(), Set.of());
		}
		if (accepted.workflows() != null && !keysOf(accepted.workflows()).equals(keysOf(current.workflows()))) {
			return use.workflowsUsing(sender, current.name(), accepted.workflows());
		}
		return UsingWorkflows.NONE;
	}

	/** @return a new set with the workflow keys of the workflow limit; empty for a global variable without one */
	private static Set<String> keysOf(List<String> workflowLimit) {
		return workflowLimit == null ? new HashSet<>() : new HashSet<>(workflowLimit);
	}

	private ChangeResult keep(UserPrincipal sender, GlobalVariableView current,
			ChangeBody.Examined.Accepted accepted) {
		GlobalVariableFields fields = new GlobalVariableFields(accepted.name(), accepted.value(),
				accepted.description(), accepted.workflows(), accepted.secret(), accepted.addresses());
		return switch (variables.update(sender, current.key(), current.revision(), fields)) {
			case UpdateResult.Updated updated -> new ChangeResult.Changed(updated.variable());
			case UpdateResult.NameInUse _ -> new ChangeResult.Refused(GlobalVariableError.NAME_IN_USE);
			case UpdateResult.NotFound _ -> new ChangeResult.Refused(GlobalVariableError.NOT_FOUND);
			case UpdateResult.RevisionMismatch _ -> new ChangeResult.Refused(GlobalVariableError.REVISION_MISMATCH);
		};
	}

}
