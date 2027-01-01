package io.opencelium.core.testsupport;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.mockito.stubbing.Answer;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;

public final class OtherWrite {

	private OtherWrite() {
	}

	/// Runs the write 1 time, as soon as a request examined each of the workflows the given number of times. Without a
	/// workflow key, it runs after the first examination. It runs on another thread, so that the login of the request
	/// stays as it is.
	public static AtomicBoolean afterExaminations(WorkflowsForTriggers spy, int times, Runnable write,
			String... workflowKeys) {
		AtomicBoolean done = new AtomicBoolean();
		Map<String, Integer> examinations = new ConcurrentHashMap<>();
		Answer<Object> withTheWrite = invocation -> {
			Object found = invocation.callRealMethod();
			keysOf(invocation.getArgument(1)).forEach(key -> examinations.merge(key, 1, Integer::sum));
			boolean examined = Stream.of(workflowKeys).allMatch(key -> examinations.getOrDefault(key, 0) >= times);
			if (examined && done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(write).join();
			}
			return found;
		};
		willAnswer(withTheWrite).given(spy).find(any(), any(), any());
		willAnswer(withTheWrite).given(spy).findByKeys(any(), any(), any());
		return done;
	}

	/// Runs the write 1 time, directly before core reads this secret. It runs on another thread, as in
	/// [#afterExaminations]: core reads a secret with the tenant of its thread.
	public static AtomicBoolean beforeTheReadOfTheSecret(SecretProvider spy, String secretId, Runnable write) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(read -> {
			if (read.getArgument(0, SecretReference.class).id().equals(secretId) && done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(write).join();
			}
			return read.callRealMethod();
		}).given(spy).read(any());
		return done;
	}

	/// Runs the write 1 time, directly after core stored a secret. It runs on another thread, as in [#afterExaminations].
	public static AtomicBoolean afterTheWriteOfTheSecret(SecretProvider spy, Runnable write) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(store -> {
			Object stored = store.callRealMethod();
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(write).join();
			}
			return stored;
		}).given(spy).store(any(), any());
		return done;
	}

	/// Runs the write 1 time, directly before core changes a document of the type. It runs on another thread, as in
	/// [#afterExaminations].
	public static AtomicBoolean beforeTheChange(TenantDocuments spy, Class<? extends TenantDocument> type,
			Runnable write) {
		AtomicBoolean done = new AtomicBoolean();
		Answer<Object> afterTheWrite = after(write, done);
		willAnswer(afterTheWrite).given(spy).update(eq(type), any(), any());
		willAnswer(afterTheWrite).given(spy).findAndModify(eq(type), any(), any());
		return done;
	}

	/// Runs the write 1 time, directly before core changes this field of a document. It runs on another thread, as in
	/// [#afterExaminations].
	public static AtomicBoolean beforeTheChangeOf(String field, TenantDocuments spy, Runnable write) {
		AtomicBoolean done = new AtomicBoolean();
		Answer<Object> afterTheWrite = after(write, done);
		willAnswer(afterTheWrite).given(spy).update(any(), any(), argThat(change -> change.modifies(field)));
		willAnswer(afterTheWrite).given(spy).findAndModify(any(), any(), argThat(change -> change.modifies(field)));
		return done;
	}

	/// Runs the write 1 time, directly before core deletes a document of the type. It runs on another thread, as in
	/// [#afterExaminations].
	public static AtomicBoolean beforeTheDelete(TenantDocuments spy, Class<? extends TenantDocument> type,
			Runnable write) {
		AtomicBoolean done = new AtomicBoolean();
		Answer<Object> afterTheWrite = after(write, done);
		willAnswer(afterTheWrite).given(spy).delete(eq(type), any());
		willAnswer(afterTheWrite).given(spy).findAndDelete(eq(type), any());
		return done;
	}

	private static Answer<Object> after(Runnable write, AtomicBoolean done) {
		return invocation -> {
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(write).join();
			}
			return invocation.callRealMethod();
		};
	}

	private static List<String> keysOf(Object keyOrKeys) {
		return keyOrKeys instanceof Collection<?> keys ? keys.stream().map(String.class::cast).toList()
				: List.of((String) keyOrKeys);
	}

}
