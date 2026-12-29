package io.opencelium.core.invoker.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.JsonObjectBody;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.store.InvokerService;
import io.opencelium.core.invoker.store.InvokerWithRevision;
import io.opencelium.core.invoker.store.ReplaceResult;

@Service
final class InvokerChangeService {

	private final InvokerService invokers;

	private final InvokerCheckService checks;

	InvokerChangeService(InvokerService invokers, InvokerCheckService checks) {
		this.invokers = invokers;
		this.checks = checks;
	}

	ChangeResult change(UserPrincipal sender, String key, IfMatch ifMatch, boolean json, InputStream body)
			throws IOException {
		return examine(sender, key, ifMatch, json, InvokerError.CHANGE_NOT_JSON, body,
				admitted -> keepFullInvoker(sender, key, admitted));
	}

	ChangeResult changeOperation(UserPrincipal sender, String key, String operationId, IfMatch ifMatch, boolean json,
			InputStream body) throws IOException {
		return examine(sender, key, ifMatch, json, InvokerError.OPERATION_NOT_JSON, body,
				admitted -> keepOperation(sender, key, operationId, admitted));
	}

	ChangeResult patch(UserPrincipal sender, String key, IfMatch ifMatch, boolean mergePatch, InputStream body)
			throws IOException {
		return examine(sender, key, ifMatch, mergePatch, InvokerError.PATCH_NOT_JSON, body,
				admitted -> keepParts(sender, key, admitted));
	}

	/**
	 * The order of the checks is a security rule: the access first, then the revision number, and only then the body. A
	 * sender without access must learn nothing about the invoker or the body.
	 */
	private ChangeResult examine(UserPrincipal sender, String key, IfMatch ifMatch, boolean acceptedType,
			InvokerError notAccepted, InputStream body, Function<Admitted, ChangeResult> rest) throws IOException {
		try {
			OptionalLong stored = invokers.revisionForEdit(sender, key);
			if (stored.isEmpty()) {
				return refused(InvokerError.INVOKER_NOT_FOUND);
			}
			Optional<InvokerError> unmet = unmetRevision(ifMatch, stored.getAsLong());
			if (unmet.isPresent()) {
				return refused(unmet.get());
			}
			if (!acceptedType) {
				return refused(notAccepted);
			}
			long limit = checks.maxFileBytes();
			byte[] bytes = body.readNBytes(Math.toIntExact(limit + 1));
			if (bytes.length > limit) {
				return refused(InvokerError.INVOKER_TOO_LARGE);
			}
			// Again: a client can hold back the body, and the owner can take the access away in the meantime.
			OptionalLong afterBody = invokers.revisionForEdit(sender, key);
			if (afterBody.isEmpty()) {
				return refused(InvokerError.INVOKER_NOT_FOUND);
			}
			if (afterBody.getAsLong() != stored.getAsLong()) {
				return refused(InvokerError.REVISION_MISMATCH);
			}
			return rest.apply(new Admitted(stored.getAsLong(), bytes));
		}
		catch (ResourceAccessDeniedException refusal) {
			return new ChangeResult.Denied(refusal);
		}
	}

	private ChangeResult keepFullInvoker(UserPrincipal sender, String key, Admitted admitted) {
		Optional<JsonObjectBody> change = JsonObjectBody.parse(admitted.bytes());
		if (change.isEmpty()) {
			return refused(InvokerError.INVALID_CHANGE_BODY);
		}
		return checkAndReplace(sender, key, admitted.revision(), change.get());
	}

	private ChangeResult keepOperation(UserPrincipal sender, String key, String operationId, Admitted admitted) {
		Optional<JsonObjectBody> operation = JsonObjectBody.parse(admitted.bytes());
		if (operation.isEmpty()) {
			return refused(InvokerError.INVALID_OPERATION_BODY);
		}
		return onStoredForm(sender, key, admitted.revision(),
				stored -> switch (JsonFormMerge.replaceOperation(stored, operationId, operation.get().fields())) {
					case OperationMerge.Merged merged ->
						checkAndReplace(sender, key, admitted.revision(), merged.jsonForm());
					case OperationMerge.OtherId _ -> refused(InvokerError.OPERATION_ID_MISMATCH);
					case OperationMerge.UnknownId _ -> refused(InvokerError.OPERATION_NOT_FOUND);
				});
	}

	private ChangeResult keepParts(UserPrincipal sender, String key, Admitted admitted) {
		Optional<JsonObjectBody> parts = JsonObjectBody.parse(admitted.bytes());
		if (parts.isEmpty()) {
			return refused(InvokerError.INVALID_PATCH_BODY);
		}
		return onStoredForm(sender, key, admitted.revision(),
				stored -> JsonFormMerge.patch(stored, parts.get().fields())
					.map(merged -> checkAndReplace(sender, key, admitted.revision(), merged))
					.orElseGet(() -> refused(InvokerError.INVALID_PATCH_BODY)));
	}

	private ChangeResult onStoredForm(UserPrincipal sender, String key, long revision,
			Function<Map<String, Object>, ChangeResult> change) {
		Optional<InvokerWithRevision> stored = invokers.readForEdit(sender, key);
		if (stored.isEmpty()) {
			return refused(InvokerError.INVOKER_NOT_FOUND);
		}
		if (stored.get().revision() != revision) {
			return refused(InvokerError.REVISION_MISMATCH);
		}
		return change.apply(InvokerJsonForm.of(stored.get().invoker()));
	}

	private ChangeResult checkAndReplace(UserPrincipal sender, String key, long revision, JsonObjectBody jsonForm) {
		CheckResult checked = checks.check(InvokerJsonForm.read(jsonForm.fields()));
		if (!checked.valid()) {
			return new ChangeResult.Invalid(checked.errors());
		}
		return replace(sender, key, revision, checked);
	}

	private static Optional<InvokerError> unmetRevision(IfMatch ifMatch, long stored) {
		return switch (ifMatch) {
			case IfMatch.Missing _ -> Optional.of(InvokerError.REVISION_REQUIRED);
			case IfMatch.NoRevision _ -> Optional.of(InvokerError.REVISION_MISMATCH);
			case IfMatch.Revision read ->
				read.number() == stored ? Optional.empty() : Optional.of(InvokerError.REVISION_MISMATCH);
		};
	}

	private ChangeResult replace(UserPrincipal sender, String key, long revision, CheckResult checked) {
		return switch (invokers.replace(sender, key, revision, checked.invoker())) {
			case ReplaceResult.Replaced replaced -> new ChangeResult.Changed(checked.invoker(), replaced.revision());
			case ReplaceResult.UnknownKey _ -> refused(InvokerError.INVOKER_NOT_FOUND);
			case ReplaceResult.OtherRevision _ -> refused(InvokerError.REVISION_MISMATCH);
			case ReplaceResult.NameInUse _ -> refused(InvokerError.INVOKER_NAME_IN_USE);
		};
	}

	private static ChangeResult refused(InvokerError error) {
		return new ChangeResult.Refused(error);
	}

	private record Admitted(long revision, byte[] bytes) {

		@Override
		public String toString() {
			return "Admitted[revision=" + revision + "]";
		}

	}

}
