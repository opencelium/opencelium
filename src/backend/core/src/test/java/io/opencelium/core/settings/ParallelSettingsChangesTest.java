package io.opencelium.core.settings;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ParallelSettingsChangesTest extends ParallelSettingsChanges {

	private static final String INSTALLATION_ACCOUNTS = groupOf(SettingOwner.INSTALLATION) + "." + ACCOUNTS;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ParallelSettingsChangesTest.class, () -> dataDir);
	}

	@Autowired
	MongoTemplate mongo;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	SettingsService settingsOfTheApi;

	@Autowired
	ParallelChange duringTheRuleOfTheApi;

	@Override
	TenantId tenant() {
		return TenantId.SELF_HOST;
	}

	@Override
	MongoTemplate databaseOf(SettingOwner owner) {
		return mongo;
	}

	@Test
	void patchGivesStatus409SettingsChangedAndNoValueWhenAParallelChangeSavesTheSameList() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String parallelPassword = "Pw-" + UUID.randomUUID();
		String password = "Pw-" + UUID.randomUUID();
		duringTheRuleOfTheApi.is(() -> settingsOfTheApi.change(Map.of(groupOf(SettingOwner.INSTALLATION),
				Map.of(ACCOUNTS, List.of(account("a", "parallel", parallelPassword))))));

		MvcTestResult change = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(INSTALLATION_ACCOUNTS,
				jsonMapper.writeValueAsString(List.of(account("a", "last", password)))));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, "settings-changed");
		assertThat(change).bodyText().doesNotContain(password).doesNotContain(parallelPassword);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson()
			.extractingPath(SettingsRequests.valuePath(INSTALLATION_ACCOUNTS) + "[0]['label']")
			.isEqualTo("parallel");
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class AccountsOfTheApi {

		@Bean
		ParallelChange duringTheRuleOfTheApi() {
			return new ParallelChange();
		}

		@Bean
		SettingDefinition accountsSetting(ParallelChange duringTheRuleOfTheApi) {
			return accountsOf(SettingOwner.INSTALLATION, duringTheRuleOfTheApi);
		}

	}

}
