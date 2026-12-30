package io.opencelium.core.trigger.call;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.dispatch.RunStartsForWebhooks;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.trigger.webhook.AccessKeyPlace;
import io.opencelium.core.trigger.webhook.CalledWebhook;
import io.opencelium.core.trigger.webhook.CalledWebhookService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class WebhookCallServiceTest {

	private static final String KEY = "7c20e1";

	private static final String ACCESS_KEY = "text-of-an-access-key";

	private static final String VALUE = "value-of-the-call";

	private static final byte[] BODY = VALUE.getBytes(StandardCharsets.UTF_8);

	private final CalledWebhookService webhooks = mock(CalledWebhookService.class);

	private final RunStartsForWebhooks starts = mock(RunStartsForWebhooks.class);

	private final WebhookCallService calls = new WebhookCallService(webhooks, starts,
			TenantRunnerFixture.inTheCloudMode(), mock(ParameterCheck.class));

	private final Lines lines = new Lines();

	@BeforeEach
	void readTheLog() {
		lines.start();
		loggerOfTheCalls().addAppender(lines);
	}

	@AfterEach
	void endTheReadOfTheLog() {
		loggerOfTheCalls().detachAppender(lines);
	}

	@Test
	void callWritesOneLineWithTheTenantAndTheWebhookKeyAndNoAccessKeyWhenTheStartFails() {
		given(webhooks.findTenantOf(KEY)).willReturn(Optional.of(TenantId.of("acme")));
		given(webhooks.findForCall(KEY, ACCESS_KEY, AccessKeyPlace.LINK))
			.willReturn(Optional.of(new CalledWebhook(KEY, "w-1", "Ticket system", List.of(), null)));
		given(starts.start(any())).willThrow(new IllegalStateException("a stored value and " + ACCESS_KEY));

		CallResult result = calls.callWithAnAccessKey(KEY, ACCESS_KEY, AccessKeyPlace.LINK, () -> Optional.of(BODY),
				WebhookCallServiceTest::startData);

		assertThat(result).isInstanceOf(CallResult.Failed.class);
		assertThat(lines.texts).singleElement()
			.asString()
			.contains("[acme]", KEY, IllegalStateException.class.getName())
			.doesNotContain(ACCESS_KEY, "a stored value", "Ticket system", VALUE);
	}

	/// The caller causes this failure, so it must not look like an error of core.
	@Test
	void callWritesAWarningWhenTheBodyOfTheCallBreaksOff() {
		given(webhooks.findTenantOf(KEY)).willReturn(Optional.of(TenantId.of("acme")));
		given(webhooks.findForCall(KEY, ACCESS_KEY, AccessKeyPlace.LINK))
			.willReturn(Optional.of(new CalledWebhook(KEY, "w-1", "Ticket system", List.of(), null)));

		CallResult result = calls.callWithAnAccessKey(KEY, ACCESS_KEY, AccessKeyPlace.LINK, () -> {
			throw new UncheckedIOException(new IOException(VALUE));
		}, WebhookCallServiceTest::startData);

		assertThat(result).isInstanceOf(CallResult.Failed.class);
		assertThat(lines.levels).containsExactly(Level.WARN);
		assertThat(lines.texts).singleElement().asString().contains("[acme]", KEY).doesNotContain(ACCESS_KEY, VALUE);
	}

	/// The read of the start data puts the body into the memory, so only a caller with the access key can cause it.
	@Test
	void callGivesNotFoundWithoutAReadOfTheStartDataWhenTheAccessKeyIsIncorrect() {
		AtomicInteger reads = new AtomicInteger();
		given(webhooks.findTenantOf(KEY)).willReturn(Optional.of(TenantId.of("acme")));
		given(webhooks.findForCall(KEY, ACCESS_KEY, AccessKeyPlace.LINK)).willReturn(Optional.empty());

		CallResult result = calls.callWithAnAccessKey(KEY, ACCESS_KEY, AccessKeyPlace.LINK, () -> {
			reads.incrementAndGet();
			return Optional.of(BODY);
		}, WebhookCallServiceTest::startData);

		assertThat(result).isInstanceOf(CallResult.NotFound.class);
		assertThat(reads).as("the reads of the body").hasValue(0);
	}

	private static RunStartData startData(CalledWebhook webhook, byte[] body) {
		return new RunStartData(Map.of("host", List.of(VALUE)), Map.of("X-Event", List.of(VALUE)),
				new String(body, StandardCharsets.UTF_8));
	}

	/// The logger of the package, so that each class of a call can write the line.
	private static Logger loggerOfTheCalls() {
		return (Logger) LoggerFactory.getLogger(WebhookCallService.class.getPackageName());
	}

	/// Reads the tenant during the write of the line, as the log pattern of the application does.
	private static final class Lines extends AppenderBase<ILoggingEvent> {

		private final List<String> texts = new ArrayList<>();

		private final List<Level> levels = new ArrayList<>();

		@Override
		protected void append(ILoggingEvent line) {
			levels.add(line.getLevel());
			texts.add("[" + line.getMDCPropertyMap().get(TenantRunner.MDC_KEY) + "] " + line.getFormattedMessage());
		}

	}

}
