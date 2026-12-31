package io.opencelium.core.variables.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.variables.shared.BodyReader;
import io.opencelium.core.variables.shared.BodyResult;
import io.opencelium.core.variables.shared.ConnectorText;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.shared.GlobalVariableFields;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.store.GlobalVariableService;
import io.opencelium.core.variables.store.UpdateResult;
import io.opencelium.core.variables.use.GlobalVariableUseCheck;
import io.opencelium.core.variables.use.GlobalVariableUses;
import io.opencelium.core.variables.use.NewValue;
import io.opencelium.core.variables.use.NewValueInConnectors;
import io.opencelium.core.variables.use.UsingConnectors;
import io.opencelium.core.variables.use.WorkflowKeyAccess;

@Service
final class GlobalVariableChangeService {

	private final GlobalVariableService variables;

	private final WorkflowKeyAccess workflowAccess;

	private final GlobalVariableUseCheck use;

	private final NewValueInConnectors connectors;

	GlobalVariableChangeService(GlobalVariableService variables, WorkflowKeyAccess workflowAccess,
			GlobalVariableUseCheck use, NewValueInConnectors connectors) {
		this.variables = variables;
		this.workflowAccess = workflowAccess;
		this.use = use;
		this.connectors = connectors;
	}

	/**
	 * The order of the checks is a security rule: the access, then the revision number, and only then the body. A
	 * sender without access must learn nothing about the key or the body.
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

	private static Optional<GlobalVariableError> unmetRevision(IfMatch ifMatch, long stored) {
		return switch (ifMatch) {
			case IfMatch.Missing _ -> Optional.of(GlobalVariableError.REVISION_REQUIRED);
			case IfMatch.NoRevision _ -> Optional.of(GlobalVariableError.REVISION_MISMATCH);
			case IfMatch.Revision given -> given.number() == stored ? Optional.empty()
					: Optional.of(GlobalVariableError.REVISION_MISMATCH);
		};
	}

	private ChangeResult examineAndKeep(UserPrincipal sender, GlobalVariableView current, GlobalVariableBody body) {
		if (body.fields().isEmpty()) {
			return new ChangeResult.Refused(GlobalVariableError.INVALID_BODY);
		}
		ChangeBody change = new ChangeBody(body);
		return switch (change.examine(current)) {
			case ChangeBody.Examined.Refused refused -> new ChangeResult.Invalid(refused.errors());
			case ChangeBody.Examined.Accepted accepted -> examineUsesAndKeep(sender, current, accepted, change);
		};
	}

	private ChangeResult examineUsesAndKeep(UserPrincipal sender, GlobalVariableView current,
			ChangeBody.Examined.Accepted accepted, ChangeBody change) {
		if (!workflowAccess.keysWithoutAccess(sender, newWorkflowKeys(current, accepted)).isEmpty()) {
			return new ChangeResult.Refused(GlobalVariableError.WORKFLOW_NOT_FOUND);
		}
		GlobalVariableUses broken = brokenUses(sender, current, accepted);
		if (!broken.isEmpty()) {
			return new ChangeResult.InUse(broken);
		}
		return keep(sender, current, accepted, change);
	}

	/**
	 * A key that the workflow limit has already needs no access: another OpenCelium user can own that workflow, or its
	 * owner has deleted it.
	 */
	private static Set<String> newWorkflowKeys(GlobalVariableView current, ChangeBody.Examined.Accepted accepted) {
		Set<String> keys = keysOf(accepted.workflows());
		keys.removeAll(keysOf(current.workflows()));
		return keys;
	}

	private GlobalVariableUses brokenUses(UserPrincipal sender, GlobalVariableView current,
			ChangeBody.Examined.Accepted accepted) {
		// Case-sensitive, as a reference is: a name with other capital letters breaks it too.
		if (!accepted.name().equals(current.name()) || accepted.secret() != current.secret()) {
			return use.usesOf(sender, current.name(), Set.of());
		}
		if (accepted.workflows() != null && !keysOf(accepted.workflows()).equals(keysOf(current.workflows()))) {
			return use.usesOf(sender, current.name(), accepted.workflows());
		}
		return GlobalVariableUses.NONE;
	}

	private static Set<String> keysOf(List<String> workflowLimit) {
		return workflowLimit == null ? new HashSet<>() : new HashSet<>(workflowLimit);
	}

	private ChangeResult keep(UserPrincipal sender, GlobalVariableView current,
			ChangeBody.Examined.Accepted accepted, ChangeBody change) {
		GlobalVariableFields fields = new GlobalVariableFields(accepted.name(), accepted.value(),
				accepted.description(), accepted.workflows(), accepted.secret(), accepted.addresses());
		// The update examines the access and the revision number again, because an HTTP client can hold back its body.
		return switch (variables.update(sender, current.key(), current.revision(), fields, change.givesValue())) {
			case UpdateResult.Updated updated -> new ChangeResult.Changed(updated.variable(),
					change.givesValue() ? applyNewValue(sender, current, updated.variable(), change) : null);
			case UpdateResult.NameInUse _ -> new ChangeResult.Refused(GlobalVariableError.NAME_IN_USE);
			case UpdateResult.NotFound _ -> new ChangeResult.Refused(GlobalVariableError.NOT_FOUND);
			case UpdateResult.RevisionMismatch _ -> new ChangeResult.Refused(GlobalVariableError.REVISION_MISMATCH);
		};
	}

	/**
	 * Only after the write of the global variable: after a failure in between, a connector waits, and no connector has
	 * an accepted address that no value gives.
	 */
	private UsingConnectors applyNewValue(UserPrincipal sender, GlobalVariableView before, GlobalVariableView after,
			ChangeBody change) {
		return connectors.apply(sender,
				new NewValue(after.name(), textOf(before), textOf(after), change.acceptsAddresses()));
	}

	private static @Nullable String textOf(GlobalVariableView variable) {
		// The view of a secret has the mask as its value, and a secret is never in an address.
		return variable.secret() ? null : ConnectorText.of(variable.value()).orElse(null);
	}

}
