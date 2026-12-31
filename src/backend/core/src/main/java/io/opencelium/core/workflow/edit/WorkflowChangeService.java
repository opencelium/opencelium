package io.opencelium.core.workflow.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.JsonSize;
import io.opencelium.core.workflow.shared.PatchBodyResult;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.store.ReplaceResult;
import io.opencelium.core.workflow.store.WorkflowForChange;
import io.opencelium.core.workflow.store.WorkflowService;

@Service
final class WorkflowChangeService {

	private final WorkflowService workflows;

	WorkflowChangeService(WorkflowService workflows) {
		this.workflows = workflows;
	}

	ChangeResult change(UserPrincipal sender, String key, IfMatch ifMatch, String contentType, Long contentLength,
			InputStream body) throws IOException {
		return afterTheRevision(sender, key, ifMatch,
				revision -> switch (BodyReader.readRequest(contentType, contentLength, body)) {
					case BodyResult.Refused refused -> new ChangeResult.Refused(refused.error());
					case BodyResult.Read read -> replace(sender, key, revision, read.body());
				});
	}

	ChangeResult patch(UserPrincipal sender, String key, IfMatch ifMatch, String contentType, Long contentLength,
			InputStream body) throws IOException {
		return afterTheRevision(sender, key, ifMatch,
				revision -> switch (BodyReader.readPatch(contentType, contentLength, body)) {
					case PatchBodyResult.Refused refused -> new ChangeResult.Refused(refused.error());
					case PatchBodyResult.Read read -> applyAndReplace(sender, key, revision, read.operations());
				});
	}

	/**
	 * The access comes first: a sender without access must learn nothing about the workflow. The revision number comes
	 * before the body, so that an error in the body does not hide a change of another HTTP client.
	 */
	private ChangeResult afterTheRevision(UserPrincipal sender, String key, IfMatch ifMatch, NextSteps next)
			throws IOException {
		OptionalLong stored = workflows.revisionForChange(sender, key);
		if (stored.isEmpty()) {
			return new ChangeResult.Refused(WorkflowError.NOT_FOUND);
		}
		long revision = stored.getAsLong();
		Optional<WorkflowError> unmet = unmetRevision(ifMatch, revision);
		if (unmet.isPresent()) {
			return new ChangeResult.Refused(unmet.get());
		}
		return next.from(revision);
	}

	private static Optional<WorkflowError> unmetRevision(IfMatch ifMatch, long stored) {
		return switch (ifMatch) {
			case IfMatch.Missing _ -> Optional.of(WorkflowError.REVISION_REQUIRED);
			case IfMatch.NoRevision _ -> Optional.of(WorkflowError.REVISION_MISMATCH);
			case IfMatch.Revision given -> given.number() == stored ? Optional.empty()
					: Optional.of(WorkflowError.REVISION_MISMATCH);
		};
	}

	private ChangeResult applyAndReplace(UserPrincipal sender, String key, long revision, List<?> operations) {
		Optional<WorkflowForChange> stored = workflows.findForChange(sender, key);
		if (stored.isEmpty()) {
			return new ChangeResult.Refused(WorkflowError.NOT_FOUND);
		}
		// Before the operations: one that fails must not hide a change of another HTTP client.
		if (stored.get().revision() != revision) {
			return new ChangeResult.Refused(WorkflowError.REVISION_MISMATCH);
		}
		return switch (JsonPatch.apply(operations, stored.get().body())) {
			case PatchResult.Invalid invalid ->
				new ChangeResult.OperationRefused(WorkflowError.INVALID_PATCH, invalid.operation());
			case PatchResult.Failed failed ->
				new ChangeResult.OperationRefused(WorkflowError.PATCH_FAILED, failed.operation());
			case PatchResult.Patched patched ->
				// Before the rules: they must examine no workflow that is larger than a body can be.
				JsonSize.isLargerThan(WorkflowBody.MAX_BYTES, patched.workflow().fields())
						? new ChangeResult.Refused(WorkflowError.BODY_TOO_LARGE)
						: replace(sender, key, revision, patched.workflow());
		};
	}

	private ChangeResult replace(UserPrincipal sender, String key, long revision, WorkflowBody body) {
		return switch (workflows.replace(sender, key, revision, body)) {
			case ReplaceResult.Replaced replaced -> new ChangeResult.Changed(replaced.workflow());
			case ReplaceResult.Invalid invalid -> new ChangeResult.Invalid(invalid.check());
			case ReplaceResult.TooLarge _ -> new ChangeResult.Refused(WorkflowError.BODY_TOO_LARGE);
			case ReplaceResult.NameInUse _ -> new ChangeResult.Refused(WorkflowError.NAME_IN_USE);
			case ReplaceResult.NotFound _ -> new ChangeResult.Refused(WorkflowError.NOT_FOUND);
			case ReplaceResult.RevisionMismatch _ -> new ChangeResult.Refused(WorkflowError.REVISION_MISMATCH);
		};
	}

	@FunctionalInterface
	private interface NextSteps {

		ChangeResult from(long revision) throws IOException;

	}

}
