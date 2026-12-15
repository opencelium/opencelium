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

/**
 * The change of an invoker by an OpenCelium user who has the access level {@code edit} on it: the owner, and an
 * OpenCelium user with an ACL entry that gives {@code edit} or more. The change is the full invoker, 1 operation, or
 * some parts. The invoker keeps its owner and its ACL entries. The body of the change of the full invoker is the JSON
 * form of the invoker, and the change keeps it as the new invoker. The body of the change of 1 operation is the JSON
 * form of the operation, and the body of the change of some parts has the parts that change. The service merges the
 * body of the last 2 into the JSON form of the stored invoker, so each of the 3 changes gives the check 1 JSON form of
 * the full invoker. Each change examines in the same order, and the first failure is the result:
 * <ol>
 * <li>The invoker key and the access level of the OpenCelium user. An invoker without an access level for the
 * OpenCelium user and a key that no invoker has give the same result, and an access level below {@code edit} gives the
 * refusal of the access control, before the service looks at the rest of the request.</li>
 * <li>The revision number of the request against the stored one: no revision number, or a header that is no revision
 * number, or another revision number.</li>
 * <li>The media type of the body, and its size against the setting {@code invokers.max-size-mb}. The service reads at
 * most 1 byte more than the limit, so a large body, also a body without a length, never fills the
 * memory, and it reads the body only after the first 2 steps, so a request without access reads none.</li>
 * <li>The access level and the revision number again, after the body is read. A client can hold back the body, and
 * the owner can lower or remove the access of the OpenCelium user meanwhile, so the service reads the stored revision
 * number for the access level {@code edit} a second time. An invoker that is gone, or without an access level for the
 * OpenCelium user any more, gives the result of an unknown key. A revision number other than the one of the first step
 * gives the result of another revision number. An access level below {@code edit} gives the refusal of the access
 * control.</li>
 * <li>The body as a JSON object. For the change of a part, the merge into the stored JSON form: the body must not
 * change the operation ID, the operation must exist, and a {@code PATCH} body must have only its parts. Then the
 * check of the JSON form of the full invoker, with the same rules as an invoker file.</li>
 * <li>The conditional replace, which keeps the change only when the stored revision number is still the one of the
 * request, the OpenCelium user still has an access level on the invoker, and the invoker name is free among the
 * invoker names of the owner. A replace that matches nothing reads the access again and gives the result of the
 * fourth step. An access level that drops below {@code edit} but stays after the fourth step does not stop the
 * replace: the change then counts as the earlier of the 2 writes.</li>
 * </ol>
 * The change of a part reads the stored invoker after the first 4 steps, and it refuses when the revision number of
 * that read is not the one of the request, so a change between the steps never gives a lost update.
 * <p>
 * The result and the log hold no value of the body, because a value can be a credential. The fields {@code key},
 * {@code owner} and {@code icon} of the body and the sample body of each request and response are not used.
 */
@Service
final class InvokerChangeService {

	private final InvokerService invokers;

	private final InvokerCheckService checks;

	InvokerChangeService(InvokerService invokers, InvokerCheckService checks) {
		this.invokers = invokers;
		this.checks = checks;
	}

	/**
	 * @param sender  the OpenCelium user who changes the invoker
	 * @param key     the invoker key
	 * @param ifMatch the revision number that the request gives
	 * @param json    {@code true} when the media type of the body is JSON
	 * @param body    the body of the request, read only when the first steps pass
	 * @return the result of the change
	 * @throws IOException when the stream of the body cannot be read
	 */
	ChangeResult change(UserPrincipal sender, String key, IfMatch ifMatch, boolean json, InputStream body)
			throws IOException {
		return examine(sender, key, ifMatch, json, InvokerError.CHANGE_NOT_JSON, body,
				admitted -> keepFullInvoker(sender, key, admitted));
	}

	/**
	 * @param sender      the OpenCelium user who changes the invoker
	 * @param key         the invoker key
	 * @param operationId the operation ID of the path: the operation that the body replaces
	 * @param ifMatch     the revision number that the request gives
	 * @param json        {@code true} when the media type of the body is JSON
	 * @param body        the body of the request, the JSON form of 1 operation, read only when the first steps pass
	 * @return the result of the change; the changed operation is the operation of the model with the operation ID
	 * @throws IOException when the stream of the body cannot be read
	 */
	ChangeResult changeOperation(UserPrincipal sender, String key, String operationId, IfMatch ifMatch, boolean json,
			InputStream body) throws IOException {
		return examine(sender, key, ifMatch, json, InvokerError.OPERATION_NOT_JSON, body,
				admitted -> keepOperation(sender, key, operationId, admitted));
	}

	/**
	 * @param sender      the OpenCelium user who changes the invoker
	 * @param key         the invoker key
	 * @param ifMatch     the revision number that the request gives
	 * @param mergePatch  {@code true} when the media type of the body is a JSON merge patch or JSON
	 * @param body        the body of the request, the parts that change, read only when the first steps pass
	 * @return the result of the change
	 * @throws IOException when the stream of the body cannot be read
	 */
	ChangeResult patch(UserPrincipal sender, String key, IfMatch ifMatch, boolean mergePatch, InputStream body)
			throws IOException {
		return examine(sender, key, ifMatch, mergePatch, InvokerError.PATCH_NOT_JSON, body,
				admitted -> keepParts(sender, key, admitted));
	}

	/**
	 * The first 4 steps of each change, which differ only in the media type that the body can have and in the error of
	 * another media type, and then the rest of the change. A refusal of the access control in any step, also in the
	 * rest, is the result of the change and no exception, so that the endpoint gives it to the access-denied handler.
	 *
	 * @param acceptedType {@code true} when the media type of the body is one that the change accepts
	 * @param notAccepted  the error for a body of another media type
	 * @param rest         the rest of the change, for a request that passes the 4 steps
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

	/**
	 * Reads the stored invoker for a merge. The merge and the replace both use the revision number of the request, which
	 * the read must have: another revision number means that another write changed the invoker after the examination of
	 * the header, so the change is refused as it is for any other old revision number.
	 *
	 * @param revision the revision number of the request, which the examination of the header found to be the stored one
	 * @param change   the change of the JSON form of the stored invoker, with its result
	 */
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

	/**
	 * A request that passed the first 3 steps.
	 *
	 * @param revision the revision number of the request, which is the stored one when the header was examined
	 * @param bytes    the bytes of the body, at most the size limit
	 */
	private record Admitted(long revision, byte[] bytes) {

		@Override
		public String toString() {
			return "Admitted[revision=" + revision + "]";
		}

	}

}
