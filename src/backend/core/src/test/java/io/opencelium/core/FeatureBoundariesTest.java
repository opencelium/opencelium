package io.opencelium.core;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.JavaPackage;
import org.springframework.modulith.core.NamedInterface;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The boundaries of the feature packages of core. A feature package is a package directly under
 * {@code io.opencelium.core}. Its {@code package-info.java} names each other feature that it can use. A sub-package is
 * private to its feature, unless the sub-package or a type in it has a name of its own, which another feature must
 * also name.
 */
class FeatureBoundariesTest {

	private static final ApplicationModules FEATURES = ApplicationModules.of(CoreApplication.class);

	/** The feature that holds the keys, and the start of each of its names in the list of another feature. */
	private static final String SECRETS = "secrets";

	private static final String SECRETS_NAME = SECRETS + "::";

	/** Each name that opens types of the secrets, and the 1 feature that can have that name in its list. */
	private static final Map<String, String> KEY_GROUPS = Map.of("token-signature", "auth", "root-key", "setup");

	/**
	 * The features make no dependency cycle, no feature uses a private sub-package of another feature, and no feature
	 * uses a feature that its list does not name. The report of a failure names the classes.
	 */
	@Test
	void featuresKeepTheirBoundariesWhenTheCodeOfCoreIsExamined() {
		FEATURES.verify();
	}

	/**
	 * A feature without a list can use each other feature. An open feature shows each of its sub-packages and is not
	 * part of the search for a dependency cycle. The boundaries would not hold for either of them.
	 */
	@Test
	void eachFeatureIsClosedAndListsTheFeaturesThatItCanUse() {
		List<String> withoutBoundary = FEATURES.stream()
			.filter(feature -> feature.isOpen()
					|| allowedBy(feature.getBasePackage()).contains(ApplicationModule.OPEN_TOKEN))
			.map(feature -> feature.getIdentifier().toString())
			.toList();

		assertThat(FEATURES.stream()).as("the features of core").isNotEmpty();
		assertThat(withoutBoundary).as("features that are open or have no list in their package-info.java").isEmpty();
	}

	/**
	 * The token signature is for the authentication only, and the root-key operations are for the setup only. The
	 * secrets have no other name, so no second name can open the same types to another feature.
	 */
	@Test
	void onlyOneFeatureNamesEachGroupOfKeyTypes() {
		List<String> names = FEATURES.getModuleByName(SECRETS).orElseThrow().getNamedInterfaces().stream()
			.filter(NamedInterface::isNamed)
			.map(NamedInterface::getName)
			.toList();
		List<String> wrong = FEATURES.stream()
			.flatMap(feature -> allowedBy(feature.getBasePackage()).stream()
				.map(name -> name.replace(" ", ""))
				.filter(name -> !canName(feature.getIdentifier().toString(), name))
				.map(name -> feature.getIdentifier() + " names " + name))
			.toList();

		assertThat(names).as("the names that open types of the secrets").containsExactlyInAnyOrderElementsOf(
				KEY_GROUPS.keySet());
		assertThat(wrong).as("features that name a group of key types of another feature").isEmpty();
	}

	private static boolean canName(String feature, String name) {
		return !name.startsWith(SECRETS_NAME)
				|| feature.equals(KEY_GROUPS.get(name.substring(SECRETS_NAME.length())));
	}

	private static List<String> allowedBy(JavaPackage featurePackage) {
		return featurePackage.getAnnotation(ApplicationModule.class)
			.map(declaration -> List.of(declaration.allowedDependencies()))
			.orElse(List.of(ApplicationModule.OPEN_TOKEN));
	}

}
