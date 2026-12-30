package io.opencelium.core.trigger.webhook;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

class CalledWebhookServiceTest {

	private static final String KEY = "7c20e1";

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final AccessKey ACCESS_KEY = AccessKey.make();

	private final WebhookRepository webhooks = mock(WebhookRepository.class);

	private final CalledWebhookService service = new CalledWebhookService(webhooks, mock(WebhookTenantsRepository.class),
			mock(WebhookDeletion.class), Clock.fixed(NOW, ZoneOffset.UTC));

	private final ListAppender<ILoggingEvent> lines = new ListAppender<>();

	@BeforeEach
	void readTheLog() {
		lines.start();
		loggerOfTheService().addAppender(lines);
	}

	@AfterEach
	void endTheReadOfTheLog() {
		loggerOfTheService().detachAppender(lines);
	}

	@ParameterizedTest(name = "enabled: {0}")
	@CsvSource({ "false, WEBHOOK_OFF", "true, WRONG_CALL_FORM" })
	void findForCallGivesTheResultOfEachRefusalAndWrites1WarningWhenTheCountFails(boolean enabled,
			CallRefusal refusal) {
		given(webhooks.findByKey(KEY)).willReturn(Optional.of(StoredWebhookFixture
			.storedWebhook(Map.of("_id", KEY, "tenantId", "acme", "workflowKey", "4d1e90", "name", "Ticket system",
					"enabled", enabled, "callForm", "link-and-key", "parameters", List.of(), "accessKeyHash",
					ACCESS_KEY.hash()))));
		letTheCountFail(refusal);

		Optional<CalledWebhook> found = service.findForCall(KEY, ACCESS_KEY.text(), AccessKeyPlace.LINK);

		assertThat(found).as("the webhook for the call").isEmpty();
		assertWrote1WarningWithTheKeyAndTheClassOnly();
	}

	@Test
	void countRefusedWrites1WarningAndNoExceptionWhenTheCountFails() {
		letTheCountFail(CallRefusal.RUN_SKIPPED);

		assertThatNoException().isThrownBy(() -> service.countRefused(KEY, CallRefusal.RUN_SKIPPED));

		then(webhooks).should().countRefused(KEY, NOW, CallRefusal.RUN_SKIPPED);
		assertWrote1WarningWithTheKeyAndTheClassOnly();
	}

	private void letTheCountFail(CallRefusal refusal) {
		willThrow(new DataAccessResourceFailureException("a stored value and " + ACCESS_KEY.text())).given(webhooks)
			.countRefused(KEY, NOW, refusal);
	}

	/// The comparisons with the access key show no value.
	private void assertWrote1WarningWithTheKeyAndTheClassOnly() {
		assertThat(lines.list).as("the log lines").hasSize(1);
		ILoggingEvent line = lines.list.getFirst();
		assertThat(line.getLevel()).isEqualTo(Level.WARN);
		assertThat(line.getThrowableProxy()).as("the exception of the log line").isNull();
		assertThat(line.getFormattedMessage().contains(ACCESS_KEY.text())).as("the access key in the log line").isFalse();
		assertThat(line.getFormattedMessage().contains(ACCESS_KEY.hash())).as("the hash in the log line").isFalse();
		assertThat(line.getFormattedMessage()).contains(KEY, DataAccessResourceFailureException.class.getName())
			.doesNotContain("a stored value", "Ticket system");
	}

	private static Logger loggerOfTheService() {
		return (Logger) LoggerFactory.getLogger(CalledWebhookService.class);
	}

}
