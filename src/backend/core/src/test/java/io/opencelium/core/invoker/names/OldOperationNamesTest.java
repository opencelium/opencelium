package io.opencelium.core.invoker.names;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class OldOperationNamesTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("namesWithTheirIds")
	void idOfGivesATextWithTheFormOfAnIdWhenTheOldNameHasEachKindOfCharacter(String name, String id) {
		assertThat(OldOperationNames.idOf(name)).isEqualTo(id);
	}

	static Stream<Arguments> namesWithTheirIds() {
		return Stream.of(arguments("GetVM", "GetVM"), arguments("list-hosts_2", "list-hosts_2"),
				arguments("cmdb.objects.read", "cmdb_objects_read"), arguments("Get VM/list", "Get_VM_list"),
				arguments("getGröße", "getGr__e"), arguments("get\uD83D\uDE00all", "get_all"),
				arguments("1stCall", "op_1stCall"), arguments("_private", "op__private"), arguments("Über", "op__ber"),
				arguments("", "op_"), arguments("v".repeat(120), "v".repeat(100)),
				arguments("1".repeat(100), "op_" + "1".repeat(97)));
	}

}
