package io.opencelium.core.dispatch;

import io.opencelium.core.auth.UserPrincipal;

public interface RunStartService {

	RunStartResult start(UserPrincipal sender, String key);

}
