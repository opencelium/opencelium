/**
 * The connectors: the make of a connector from an invoker, with the values of the items of the invoker, the read of 1
 * connector with its masked values, the list of the connectors that an OpenCelium user owns or that are shared with it,
 * with the access level of the user in each entry, and the list of each connector of the tenant for the tenant admin,
 * the change of the fields and of the values of a connector, the delete of 1 connector or of a list of connectors,
 * the read and the change of the ACL entries of a connector, and the test of a connector with the result of its last
 * test and the values of step items that the connector keeps between its requests. It also gives the workflows the
 * connectors that an OpenCelium user can use in a node, and the public items that an expression of the node can name.
 * For a run, it examines the connectors of the nodes for the owner of the workflow and gives their data.
 * <p>
 * <b>API for other features:</b> {@code UsableConnectors} of the part {@code nodes}, through the name
 * {@code connector::workflows}, and {@code RunConnectors} with {@code RunGathering} and its result {@code RunConnector}
 * of the part {@code runs}, through the name {@code connector::runs}. Each other type is in a sub-package, which other
 * features cannot use.
 * <p>
 * <b>Parts</b>:
 * <ul>
 * <li>{@code store}: the make, the read, the list, the change of the fields, the change of the values with the writes
 * of the secrets, the delete of 1 connector or of a list with the delete of its secrets, the stored connectors and the
 * endpoints of the make, the read and the list. A stored connector keeps its proxy: the mode, and for the mode
 * {@code own} the proxy URL, the proxy username and the secret ID of the proxy password, which is 1 secret of the
 * tenant. The make writes it with the secrets of the values, a change of the proxy writes the new proxy password
 * first and deletes the replaced one after the update, and the delete of the connector deletes it. It also gives the
 * connector for a test with its stored proxy and a supplier of its secrets and of its proxy password, and keeps the
 * result of a test with the revision number of the connector that the test read. The read and the list show that
 * result only while the invoker has the revision number that it had at the start of the test, which they get through
 * the name {@code invoker::connectors} without an access level on the invoker, and a change of the values, of the
 * proxy or of the time limit removes it. The stored connector keeps its connector session too: the revision number of
 * the invoker and, for each kept value of a step item, the item name, the secret ID and the end of the lifetime. Each
 * kept value is 1 secret of the tenant. The write of the connector session has its own service. It keeps the revision
 * number of the connector, writes the new secrets first, replaces the stored connector session only while it is still
 * the one that the write read, and deletes the replaced secrets after the update; its end removes the connector session
 * that a write stored, only while it is still the stored one. The read shows the connector session only while the
 * invoker has the revision number that it had when core kept the values. Every change that removes the result of the
 * last test, and the delete, also remove the secrets of the kept values: the update of such a change gives the connector
 * as it was before it, so the change deletes the secrets of the connector session that it removed. It also gives the
 * invoker feature the invoker keys that the connectors use, through the contract of the name
 * {@code invoker::in-use}. It also gives the share service the owner and the ACL
 * entries of a connector, and replaces them, through the contract of the feature {@code share}. {@code ConnectorMove}
 * implements the contract of the name {@code user::owned-resources}: it gives the connectors of a deleted OpenCelium
 * user to a new owner with a move mark, and removes the ACL entries for that OpenCelium user. A change of the values
 * that gives each kept credential again removes the move mark.</li>
 * <li>{@code edit}: the endpoints of the change of the fields and of the values, the body of each change and the order
 * of its checks: the connector and the access level, the invoker for the values, the revision number, and the body.
 * It also has the endpoints of the delete of 1 connector and of a list, and the body of the delete of a list.</li>
 * <li>{@code access}: the endpoints of the read of the owner and the ACL entries of a connector and of the change of 1
 * ACL entry. Each endpoint makes 1 call of the share service, which holds the rules of a share.</li>
 * <li>{@code test}: the endpoint of the test of a connector, the line that lets core do only a few tests at the same
 * time for each OpenCelium user and for all of them together, and the order of the checks of a test: the connector with the
 * access level {@code execute}, the invoker with a test operation, the required items without a value, and the address
 * of each request that the test can send. It sends the authentication steps that the test operation needs and then the
 * test operation with the run of the authentication steps of the module {@code execution}, through the effective proxy
 * of the connector, which the feature {@code proxy} gives after the addresses are accepted, and with the kept values of
 * the connector from {@code session}. It gives the status of the result from the reason and the status code of the last
 * request of the run, and the ID of the authentication step that failed, and it keeps the result through
 * {@code store}. It reads the test operation and the authentication
 * steps of the invoker without an access level on the invoker, through the name {@code invoker::connectors}.</li>
 * <li>{@code session}: the kept values of the step items of a connector, as the contract of the module {@code execution}
 * sees them. It gives a test the valid kept values of the connector and keeps the values that the authentication steps
 * of the test give, each until the end of its lifetime, through the write of the connector session in {@code store}. It
 * keeps nothing when a step cannot go out, and it ends the values that it kept when the test request does not go out or
 * when a value makes a step incorrect.</li>
 * <li>{@code nodes}, {@code UsableConnectors}: the connector keys of a list on which an OpenCelium user has the access
 * level {@code execute}, for the nodes of a workflow. It reads them through {@code store}, and it gives no other field
 * of a connector. For each of these connectors, it also gives the names among the given item names that are public items
 * of the invoker. It reads the items without an access level on the invoker, through the name
 * {@code invoker::connectors}, for 1 invoker at a time, and keeps only the given names. The name
 * {@code connector::workflows} opens only this class, to the workflow feature only.</li>
 * <li>{@code runs}, {@code RunConnectors}: for each connector key of the nodes of a workflow, the data of the connector
 * for the engine with the secret references of its secrets, or the reason why a run cannot use it. The owner of the
 * workflow needs the access level {@code execute} on it, whoever starts the run, and each required item of the invoker
 * needs a value. The part decrypts no secret. It gets the access and the invokers of the connectors through
 * {@code store} without a value, then the parts of the invoker without an access level on it through the name
 * {@code invoker::connectors}, for 1 invoker at a time, and the connectors through {@code store}, 1 at a time. The
 * feature {@code proxy} gives the effective proxy, with 1 read of the global proxy for each start. The part also gives
 * the caller the global proxy of this read, for the nodes without a connector. The data has a limit, which the caller
 * gives, and the part tells the caller how much of it is still free. A reason holds no value and no name of a
 * connector, and only as many names of items as the caller permits. The name {@code connector::runs} opens only its
 * types, to the feature that starts the runs only.</li>
 * <li>{@code values}, {@code ConnectorValues}: the value rules of a make, the merge and the value rules of a change
 * with the rule of a kept credential, which also applies when a change sends the requests through another proxy, and
 * which applies to the owner only for a connector with the move mark, the values and the missing items of a read, from
 * the items of the invoker, and the accepted addresses of a connector, from the request URLs of the invoker and the
 * public values: the make sets them, and a change of the values sets them again only when it accepts them.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the error responses, the field errors of a body with their problem
 * codes, the rules of the name, the description and the time limit of a connector with the value type of these 3
 * fields, the rules of the field {@code proxy} of a make and of a change with the stored connector proxy, the read
 * form of a connector with its proxy, the result of its last test and its connector session, and the limit and the
 * refusal of a request body.
 * It uses the value errors and the mask of {@code values} and no other part, the proxy mode of the feature
 * {@code proxy}, and the reader of the proxy URL form of the module {@code execution}.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "proxy", "proxy::runs", "share", "share::move",
		"tenant", "user::owned-resources", "user::username-lookup", "invoker::connectors", "invoker::in-use" })
package io.opencelium.core.connector;

import org.springframework.modulith.ApplicationModule;
