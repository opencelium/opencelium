package io.opencelium.core.trigger.call;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import io.opencelium.common.tenant.TenantId;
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

	private final CalledWebhookService webhooks = mock(CalledWebhookService.class);

	private final RunStartsForWebhooks starts = mock(RunStartsForWebhooks.class);

	private final WebhookCallService calls = new WebhookCallService(webhooks, starts,
			TenantRunnerFixture.inTheCloudMode());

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
			.willReturn(Optional.of(new CalledWebhook(KEY, "w-1", "Ticket system")));
		given(starts.start(any())).willThrow(new IllegalStateException("a stored value and " + ACCESS_KEY));

		CallResult result = calls.call(KEY, ACCESS_KEY, AccessKeyPlace.LINK);

		assertThat(result).isInstanceOf(CallResult.Failed.class);
		assertThat(lines.texts).singleElement()
			.asString()
			.contains("[acme]", KEY, IllegalStateException.class.getName())
			.doesNotContain(ACCESS_KEY, "a stored value", "Ticket system");
	}

	/// The logger of the package, so that each class of a call can write the line.
	private static Logger loggerOfTheCalls() {
		return (Logger) LoggerFactory.getLogger(WebhookCallService.class.getPackageName());
	}

	/// Reads the tenant during the write of the line, as the log pattern of the application does.
	private static final class Lines extends AppenderBase<ILoggingEvent> {

		private final List<String> texts = new ArrayList<>();

		@Override
		protected void append(ILoggingEvent line) {
			texts.add("[" + line.getMDCPropertyMap().get(TenantRunner.MDC_KEY) + "] " + line.getFormattedMessage());
		}

	}

}
