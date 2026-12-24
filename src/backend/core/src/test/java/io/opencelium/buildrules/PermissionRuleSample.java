package io.opencelium.buildrules;

import io.opencelium.core.authz.MemberOnly;

/** Obeys the rule "only core.authz examines a role": the endpoint names a permission rule of the access control. */
class PermissionRuleSample {

	@MemberOnly
	void change() {
	}

}
